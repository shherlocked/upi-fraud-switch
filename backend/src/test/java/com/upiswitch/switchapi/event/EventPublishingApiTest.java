package com.upiswitch.switchapi.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import com.upiswitch.switchapi.ledger.LedgerEntryRepository;
import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Events observed end to end through the real transfer API. Commits are real (no class-level
 * {@code @Transactional}) so AFTER_COMMIT listeners actually run. Every test uses uniquely named
 * accounts and removes all their rows afterwards; the seeded ACC1001-ACC1005 accounts are never
 * touched.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(InMemoryEventPublisher.class)
class EventPublishingApiTest {

	private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

	private static final String MY_ACCOUNTS = "SELECT id FROM accounts WHERE account_number LIKE 'EVT" + RUN_ID + "%'";

	private static final String MY_TRANSACTIONS = "SELECT id FROM transactions WHERE from_account_id IN ("
			+ MY_ACCOUNTS + ") OR to_account_id IN (" + MY_ACCOUNTS + ")";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private TransactionRepository transactionRepository;

	@Autowired
	private InMemoryEventPublisher eventPublisher;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	/**
	 * Not used by most tests: the real ledger repository stays in place unless a test stubs it.
	 * Stubbing it lets one test fail the ledger write and prove a rolled-back transfer emits nothing.
	 */
	@MockitoBean
	private LedgerEntryRepository ledgerEntryRepository;

	private final List<String> createdAccountNumbers = new ArrayList<>();

	@BeforeEach
	void setUp() {
		createdAccountNumbers.clear();
		eventPublisher.clear();
	}

	@AfterEach
	void cleanUp() {
		reset(ledgerEntryRepository);
		if (createdAccountNumbers.isEmpty()) {
			return;
		}
		jdbcTemplate.update("DELETE FROM fraud_flags WHERE transaction_id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM ledger_entries WHERE transaction_id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM transactions WHERE id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM accounts WHERE account_number LIKE 'EVT" + RUN_ID + "%'");
	}

	@Test
	void successfulTransferPublishesExactlyOneCompletedEventWithFields() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "250.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();

		List<TransactionEvent> events = eventPublisher.eventsForTransaction(transactionId);
		assertThat(events).hasSize(1);
		TransactionEvent event = events.get(0);
		assertThat(event.eventType()).isEqualTo(EventType.TRANSACTION_COMPLETED);
		assertThat(event.eventId()).isNotBlank();
		assertThat(event.occurredAt()).isNotBlank();
		assertThat(event.fromAccountNumber()).isEqualTo(sender.getAccountNumber());
		assertThat(event.toAccountNumber()).isEqualTo(receiver.getAccountNumber());
		assertThat(event.amount()).isEqualByComparingTo("250.00");
		assertThat(event.status()).isEqualTo("COMPLETED");
		assertThat(event.failureReason()).isNull();
		assertThat(event.ruleCode()).isNull();
		assertThat(event.severity()).isNull();
		assertThat(event.reason()).isNull();
	}

	@Test
	void highAmountTransferPublishesCompletedPlusFraudFlagged() throws Exception {
		Account sender = createAccount("200000.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "60000.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();

		List<TransactionEvent> events = eventPublisher.eventsForTransaction(transactionId);
		assertThat(events).filteredOn(e -> e.eventType() == EventType.TRANSACTION_COMPLETED).hasSize(1);
		List<TransactionEvent> flags = events.stream()
				.filter(e -> e.eventType() == EventType.FRAUD_FLAGGED)
				.toList();
		// A large first payment to a new payee also triggers NEW_PAYEE_LARGE_AMOUNT; each stored
		// flag produces exactly one event.
		assertThat(flags).extracting(TransactionEvent::ruleCode)
				.containsExactlyInAnyOrder("HIGH_AMOUNT", "NEW_PAYEE_LARGE_AMOUNT");
		TransactionEvent flag = flags.stream().filter(e -> e.ruleCode().equals("HIGH_AMOUNT")).findFirst().orElseThrow();
		assertThat(flag.ruleCode()).isEqualTo("HIGH_AMOUNT");
		assertThat(flag.severity()).isEqualTo("HIGH");
		assertThat(flag.reason()).contains("60000.00");
		assertThat(flag.amount()).isEqualByComparingTo("60000.00");
		assertThat(flag.transactionId()).isEqualTo(transactionId);
	}

	@Test
	void insufficientFundsPublishesExactlyOneFailedEventAndNoFraudEvent() throws Exception {
		Account sender = createAccount("10.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "60000.00"))
				.andExpect(status().isUnprocessableEntity())
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();

		List<TransactionEvent> events = eventPublisher.eventsForTransaction(transactionId);
		assertThat(events).hasSize(1);
		TransactionEvent event = events.get(0);
		assertThat(event.eventType()).isEqualTo(EventType.TRANSACTION_FAILED);
		assertThat(event.status()).isEqualTo("FAILED");
		assertThat(event.failureReason()).isEqualTo("INSUFFICIENT_FUNDS");
		assertThat(events).noneMatch(e -> e.eventType() == EventType.FRAUD_FLAGGED);
	}

	@Test
	void idempotentReplayPublishesNoNewEvents() throws Exception {
		Account sender = createAccount("500.00");
		Account receiver = createAccount("0.00");
		String key = newKey();

		MvcResult first = mockMvc
				.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String transactionId = json(first).get("transactionId").asText();
		int afterFirst = eventPublisher.eventsForTransaction(transactionId).size();
		assertThat(afterFirst).isEqualTo(1);

		mockMvc.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isOk());

		assertThat(eventPublisher.eventsForTransaction(transactionId)).hasSize(afterFirst);
	}

	@Test
	void rolledBackTransferPublishesNoEvents() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("0.00");
		// The ledger write happens after the balances moved and the completion event was raised, so
		// failing it rolls the whole transfer back before the AFTER_COMMIT listener can run.
		given(ledgerEntryRepository.save(any())).willThrow(new IllegalStateException("ledger write failed"));

		mockMvc.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "250.00"))
				.andExpect(status().is5xxServerError());

		assertThat(eventPublisher.events()).isEmpty();
		assertThat(transactionsFrom(sender)).isEmpty();
	}

	private MockHttpServletRequestBuilder transferRequest(String key, String from, String to, String amount)
			throws Exception {
		return post("/api/transfers")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
						"fromAccountNumber", from,
						"toAccountNumber", to,
						"amount", new BigDecimal(amount))));
	}

	private String newKey() {
		return "evt-" + UUID.randomUUID();
	}

	private JsonNode json(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString());
	}

	private List<Transaction> transactionsFrom(Account sender) {
		return transactionRepository.findAll().stream()
				.filter(t -> t.getFromAccountId().equals(sender.getId()))
				.toList();
	}

	private Account createAccount(String balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber("EVT" + RUN_ID + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
		account.setHolderName("Event Test Holder");
		account.setBalance(new BigDecimal(balance));
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		createdAccountNumbers.add(account.getAccountNumber());
		return accountRepository.saveAndFlush(account);
	}

}
