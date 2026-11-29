package com.upiswitch.switchapi.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Fraud flagging observed end to end through the real transfer API. Like TransferApiTest this
 * commits for real, so every test creates uniquely named accounts and removes all of their rows
 * afterwards; the seeded ACC1001-ACC1005 accounts are never touched.
 */
@SpringBootTest
@AutoConfigureMockMvc
class FraudFlaggingApiTest {

	private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

	// Accounts this class created, so a flag or transaction is only removed when it involves them.
	private static final String MY_ACCOUNTS = "SELECT id FROM accounts WHERE account_number LIKE 'FRD" + RUN_ID + "%'";

	private static final String MY_TRANSACTIONS = "SELECT id FROM transactions WHERE from_account_id IN ("
			+ MY_ACCOUNTS + ") OR to_account_id IN (" + MY_ACCOUNTS + ")";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private FraudFlagRepository fraudFlagRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	private final List<UUID> createdTransactionIds = new ArrayList<>();

	@BeforeEach
	void setUp() {
		createdTransactionIds.clear();
	}

	@AfterEach
	void cleanUp() {
		jdbcTemplate.update("DELETE FROM fraud_flags WHERE transaction_id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM ledger_entries WHERE transaction_id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM transactions WHERE id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM accounts WHERE account_number LIKE 'FRD" + RUN_ID + "%'");
	}

	@Test
	void transferOverHighAmountThresholdFlagsAndStillCompletes() throws Exception {
		Account sender = createAccount("200000.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "60000.00"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();

		assertThat(rulesFor(transactionId)).contains("HIGH_AMOUNT");
		FraudFlag high = flagFor(transactionId, "HIGH_AMOUNT");
		assertThat(high.getSeverity()).isEqualTo(Severity.HIGH);
		assertThat(high.getReason()).contains("60000.00").contains("50000.00");

		assertThat(balanceOf(sender)).isEqualByComparingTo("140000.00");
		assertThat(balanceOf(receiver)).isEqualByComparingTo("60000.00");
	}

	@Test
	void smallTransferToKnownPayeeCreatesNoFlags() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("0.00");

		mockMvc.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isCreated());
		MvcResult second = mockMvc
				.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "50.00"))
				.andExpect(status().isCreated())
				.andReturn();

		assertThat(rulesFor(json(second).get("transactionId").asText())).isEmpty();
	}

	@Test
	void rapidTransfersTriggerRapidRepeat() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("0.00");

		for (int i = 0; i < 5; i++) {
			MvcResult result = mockMvc
					.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "10.00"))
					.andExpect(status().isCreated())
					.andReturn();
			json(result);
		}

		// Only the fifth transfer reaches the count of 5, so only it is flagged.
		List<UUID> rapidRepeatTransactions = createdTransactionIds.stream()
				.filter(id -> rulesFor(id.toString()).contains("RAPID_REPEAT"))
				.toList();
		assertThat(rapidRepeatTransactions).hasSize(1);
		assertThat(flagFor(rapidRepeatTransactions.get(0).toString(), "RAPID_REPEAT").getReason())
				.contains("5")
				.contains("120");
	}

	@Test
	void firstTimePayeeWithLargeAmountTriggersNewPayeeFlag() throws Exception {
		Account sender = createAccount("50000.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "15000.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();

		assertThat(rulesFor(transactionId)).contains("NEW_PAYEE_LARGE_AMOUNT");
		assertThat(flagFor(transactionId, "NEW_PAYEE_LARGE_AMOUNT").getSeverity()).isEqualTo(Severity.MEDIUM);
	}

	@Test
	void failedTransferCreatesNoFlags() throws Exception {
		Account sender = createAccount("10.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "60000.00"))
				.andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.status").value("FAILED"))
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();

		assertThat(flagsFor(transactionId)).isEmpty();
	}

	@Test
	void fraudFlagsEndpointsReturnFlagsWithTransactionContextAndFilterBySeverity() throws Exception {
		Account sender = createAccount("200000.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(sender.getAccountNumber(), receiver.getAccountNumber(), "60000.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String transactionId = json(result).get("transactionId").asText();
		String mine = "$[?(@.transactionId=='" + transactionId + "')]";

		mockMvc.perform(get("/api/fraud-flags"))
				.andExpect(status().isOk())
				.andExpect(jsonPath(mine + ".ruleCode").value(hasItem("HIGH_AMOUNT")))
				.andExpect(jsonPath(mine + ".severity").value(hasItem("HIGH")))
				.andExpect(jsonPath(mine + ".reason").value(hasItem(containsString("60000.00"))))
				.andExpect(jsonPath(mine + ".fromAccountNumber").value(hasItem(sender.getAccountNumber())))
				.andExpect(jsonPath(mine + ".toAccountNumber").value(hasItem(receiver.getAccountNumber())))
				.andExpect(jsonPath(mine + ".amount").value(hasItem(60000.00)))
				.andExpect(jsonPath(mine + ".createdAt").isNotEmpty());

		mockMvc.perform(get("/api/fraud-flags").param("severity", "HIGH"))
				.andExpect(status().isOk())
				.andExpect(jsonPath(mine + ".ruleCode").value(hasItem("HIGH_AMOUNT")));

		// A 60000 transfer to a new payee is both HIGH_AMOUNT and NEW_PAYEE_LARGE_AMOUNT, so asking
		// for MEDIUM filters out the HIGH flag of this transaction but keeps the MEDIUM one.
		mockMvc.perform(get("/api/fraud-flags").param("severity", "MEDIUM"))
				.andExpect(status().isOk())
				.andExpect(jsonPath(mine + ".ruleCode").value(hasItem("NEW_PAYEE_LARGE_AMOUNT")))
				.andExpect(jsonPath(mine + ".ruleCode").value(not(hasItem("HIGH_AMOUNT"))))
				.andExpect(jsonPath("$[?(@.severity!='MEDIUM')]").isEmpty());

		mockMvc.perform(get("/api/fraud-flags").param("severity", "LOW"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].transactionId").value(not(hasItem(transactionId))));

		mockMvc.perform(get("/api/transactions/{id}/flags", transactionId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].ruleCode").value(hasItem("HIGH_AMOUNT")));

		mockMvc.perform(get("/api/fraud-flags").param("severity", "NOT_A_SEVERITY"))
				.andExpect(status().isBadRequest());

		mockMvc.perform(get("/api/transactions/{id}/flags", UUID.randomUUID()))
				.andExpect(status().isNotFound());
	}

	private Set<String> rulesFor(String transactionId) {
		return flagsFor(transactionId).stream().map(FraudFlag::getRuleCode).collect(Collectors.toSet());
	}

	private List<FraudFlag> flagsFor(String transactionId) {
		return fraudFlagRepository.findByTransactionIdOrderByCreatedAtDescIdDesc(UUID.fromString(transactionId));
	}

	private FraudFlag flagFor(String transactionId, String ruleCode) {
		return flagsFor(transactionId).stream()
				.filter(f -> f.getRuleCode().equals(ruleCode))
				.findFirst()
				.orElseThrow();
	}

	private MockHttpServletRequestBuilder transferRequest(String from, String to, String amount) throws Exception {
		return post("/api/transfers")
				.header("Idempotency-Key", "fraud-" + UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
						"fromAccountNumber", from,
						"toAccountNumber", to,
						"amount", new BigDecimal(amount))));
	}

	private JsonNode json(MvcResult result) throws Exception {
		JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
		Optional.ofNullable(body.get("transactionId"))
				.map(JsonNode::asText)
				.map(UUID::fromString)
				.ifPresent(createdTransactionIds::add);
		return body;
	}

	private Account createAccount(String balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber("FRD" + RUN_ID + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
		account.setHolderName("Fraud Test Holder");
		account.setBalance(new BigDecimal(balance));
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		return accountRepository.saveAndFlush(account);
	}

	private BigDecimal balanceOf(Account account) {
		return jdbcTemplate.queryForObject("SELECT balance FROM accounts WHERE id = ?", BigDecimal.class,
				account.getId());
	}

}
