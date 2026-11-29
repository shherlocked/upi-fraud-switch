package com.upiswitch.switchapi.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import com.upiswitch.switchapi.ledger.LedgerEntry;
import com.upiswitch.switchapi.ledger.LedgerEntryRepository;
import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

/**
 * Exercises real commits, so this class is deliberately NOT @Transactional. Each test creates its
 * own uniquely named accounts and removes them (and their rows) afterwards; the seeded
 * ACC1001-ACC1005 accounts are never modified.
 */
@SpringBootTest
@AutoConfigureMockMvc
class TransferApiTest {

	private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

	private static final BigDecimal MONEY = new BigDecimal("100.00");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private TransactionRepository transactionRepository;

	@Autowired
	private LedgerEntryRepository ledgerEntryRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	private final List<String> createdAccountNumbers = new ArrayList<>();

	@BeforeEach
	void setUp() {
		createdAccountNumbers.clear();
	}

	@AfterEach
	void cleanUp() {
		if (createdAccountNumbers.isEmpty()) {
			return;
		}
		String placeholders = String.join(",", createdAccountNumbers.stream().map(n -> "?").toList());
		Object[] args = createdAccountNumbers.toArray();
		String accountIds = "SELECT id FROM accounts WHERE account_number IN (" + placeholders + ")";
		jdbcTemplate.update("DELETE FROM fraud_flags WHERE transaction_id IN (SELECT id FROM transactions"
				+ " WHERE from_account_id IN (" + accountIds + ") OR to_account_id IN (" + accountIds + "))",
				twiceArgs(args));
		jdbcTemplate.update("DELETE FROM ledger_entries WHERE account_id IN (" + accountIds + ")", args);
		// The same parameter list is bound twice, once per IN clause.
		jdbcTemplate.update("DELETE FROM transactions WHERE from_account_id IN (" + accountIds + ")"
				+ " OR to_account_id IN (" + accountIds + ")", twiceArgs(args));
		jdbcTemplate.update("DELETE FROM accounts WHERE account_number IN (" + placeholders + ")",
				createdAccountNumbers.toArray());
	}

	@Test
	void successfulTransferMovesMoneyAndWritesDoubleEntryLedger() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("50.00");

		mockMvc.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "250.00"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andExpect(jsonPath("$.fromAccountNumber").value(sender.getAccountNumber()))
				.andExpect(jsonPath("$.toAccountNumber").value(receiver.getAccountNumber()))
				.andExpect(jsonPath("$.amount").value(250.00))
				.andExpect(jsonPath("$.failureReason").doesNotExist())
				.andExpect(jsonPath("$.transactionId").isNotEmpty())
				.andExpect(jsonPath("$.createdAt").isNotEmpty());

		assertThat(balanceOf(sender)).isEqualByComparingTo("750.00");
		assertThat(balanceOf(receiver)).isEqualByComparingTo("300.00");

		List<Transaction> transactions = transactionsBetween(sender, receiver);
		assertThat(transactions).hasSize(1);
		Transaction transaction = transactions.get(0);
		assertThat(transaction.getStatus()).isEqualTo(Transaction.Status.COMPLETED);
		assertThat(transaction.getFailureReason()).isNull();

		List<LedgerEntry> entries = ledgerEntryRepository.findByTransactionId(transaction.getId());
		assertThat(entries).hasSize(2);

		LedgerEntry debit = entryFor(entries, sender.getId());
		assertThat(debit.getDirection()).isEqualTo(LedgerEntry.Direction.DEBIT);
		assertThat(debit.getAmount()).isEqualByComparingTo("250.00");
		assertThat(debit.getBalanceAfter()).isEqualByComparingTo("750.00");

		LedgerEntry credit = entryFor(entries, receiver.getId());
		assertThat(credit.getDirection()).isEqualTo(LedgerEntry.Direction.CREDIT);
		assertThat(credit.getAmount()).isEqualByComparingTo("250.00");
		assertThat(credit.getBalanceAfter()).isEqualByComparingTo("300.00");
	}

	@Test
	void insufficientFundsReturns422AndPersistsFailedTransactionOnly() throws Exception {
		Account sender = createAccount("40.00");
		Account receiver = createAccount("10.00");

		mockMvc.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.status").value("FAILED"))
				.andExpect(jsonPath("$.failureReason").value("INSUFFICIENT_FUNDS"));

		assertThat(balanceOf(sender)).isEqualByComparingTo("40.00");
		assertThat(balanceOf(receiver)).isEqualByComparingTo("10.00");

		List<Transaction> transactions = transactionsBetween(sender, receiver);
		assertThat(transactions).hasSize(1);
		assertThat(transactions.get(0).getStatus()).isEqualTo(Transaction.Status.FAILED);
		assertThat(transactions.get(0).getFailureReason()).isEqualTo("INSUFFICIENT_FUNDS");
		assertThat(ledgerEntryRepository.findByTransactionId(transactions.get(0).getId())).isEmpty();
	}

	@Test
	void idempotentReplayMovesMoneyOnlyOnceAndReturns200WithSameId() throws Exception {
		Account sender = createAccount("500.00");
		Account receiver = createAccount("0.00");
		String key = newKey();

		MvcResult first = mockMvc
				.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String firstId = json(first).get("transactionId").asText();

		MvcResult second = mockMvc
				.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andReturn();
		String secondId = json(second).get("transactionId").asText();

		assertThat(secondId).isEqualTo(firstId);
		assertThat(balanceOf(sender)).isEqualByComparingTo("400.00");
		assertThat(balanceOf(receiver)).isEqualByComparingTo("100.00");
		assertThat(transactionsBetween(sender, receiver)).hasSize(1);
	}

	@Test
	void sameKeyWithDifferentAmountReturns409() throws Exception {
		Account sender = createAccount("500.00");
		Account receiver = createAccount("0.00");
		String key = newKey();

		mockMvc.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(), "100.00"))
				.andExpect(status().isCreated());

		mockMvc.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(), "150.00"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.error").value("Conflict"))
				.andExpect(jsonPath("$.message").isNotEmpty())
				.andExpect(jsonPath("$.timestamp").isNotEmpty());

		assertThat(balanceOf(sender)).isEqualByComparingTo("400.00");
		assertThat(balanceOf(receiver)).isEqualByComparingTo("100.00");
	}

	@Test
	void sameSenderAndReceiverReturns400() throws Exception {
		Account account = createAccount("100.00");

		mockMvc.perform(transferRequest(newKey(), account.getAccountNumber(), account.getAccountNumber(), "10.00"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Bad Request"));
	}

	@Test
	void unknownAccountReturns404() throws Exception {
		Account sender = createAccount("100.00");
		String missing = "MISSING" + RUN_ID;

		mockMvc.perform(transferRequest(newKey(), sender.getAccountNumber(), missing, "10.00"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("Not Found"))
				.andExpect(jsonPath("$.message").value("Account " + missing + " not found"));

		mockMvc.perform(transferRequest(newKey(), missing, sender.getAccountNumber(), "10.00"))
				.andExpect(status().isNotFound());

		assertThat(balanceOf(sender)).isEqualByComparingTo("100.00");
		assertThat(transactionsBetween(sender, sender)).isEmpty();
	}

	@Test
	void missingIdempotencyKeyReturns400() throws Exception {
		Account sender = createAccount("100.00");
		Account receiver = createAccount("100.00");

		mockMvc.perform(post("/api/transfers")
						.contentType(MediaType.APPLICATION_JSON)
						.content(body(sender.getAccountNumber(), receiver.getAccountNumber(), "10.00")))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Bad Request"));

		mockMvc.perform(post("/api/transfers")
						.header("Idempotency-Key", "   ")
						.contentType(MediaType.APPLICATION_JSON)
						.content(body(sender.getAccountNumber(), receiver.getAccountNumber(), "10.00")))
				.andExpect(status().isBadRequest());
	}

	@Test
	void concurrentTransfersNeverOverdrawAndConserveMoney() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("0.00");

		int attempts = 20;
		ExecutorService executor = Executors.newFixedThreadPool(attempts);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> results = new ArrayList<>();
		try {
			for (int i = 0; i < attempts; i++) {
				String key = newKey();
				results.add(executor.submit(() -> {
					start.await();
					return mockMvc
							.perform(transferRequest(key, sender.getAccountNumber(), receiver.getAccountNumber(),
									"100.00"))
							.andReturn()
							.getResponse()
							.getStatus();
				}));
			}
			start.countDown();

			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> result : results) {
				statuses.add(result.get(60, TimeUnit.SECONDS));
			}

			assertThat(statuses).filteredOn(s -> s == 201).hasSize(10);
			assertThat(statuses).filteredOn(s -> s == 422).hasSize(10);
			assertThat(statuses).filteredOn(s -> s != 201 && s != 422).isEmpty();
		}
		finally {
			executor.shutdownNow();
		}

		BigDecimal senderBalance = balanceOf(sender);
		BigDecimal receiverBalance = balanceOf(receiver);
		assertThat(senderBalance).isEqualByComparingTo("0.00");
		assertThat(senderBalance).isGreaterThanOrEqualTo(BigDecimal.ZERO);
		assertThat(receiverBalance).isEqualByComparingTo("1000.00");
		assertThat(senderBalance.add(receiverBalance)).isEqualByComparingTo("1000.00");
	}

	@Test
	void transactionEndpointsListNewestFirstAndReturnSingleTransaction() throws Exception {
		Account sender = createAccount("300.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc
				.perform(transferRequest(newKey(), sender.getAccountNumber(), receiver.getAccountNumber(), "120.00"))
				.andExpect(status().isCreated())
				.andReturn();
		String id = json(result).get("transactionId").asText();

		mockMvc.perform(get("/api/transactions/{id}", id))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.transactionId").value(id))
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andExpect(jsonPath("$.fromAccountNumber").value(sender.getAccountNumber()))
				.andExpect(jsonPath("$.toAccountNumber").value(receiver.getAccountNumber()))
				.andExpect(jsonPath("$.amount").value(120.00));

		mockMvc.perform(get("/api/transactions"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].transactionId").value(id))
				.andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.lessThanOrEqualTo(50)));

		mockMvc.perform(get("/api/transactions/{id}", UUID.randomUUID()))
				.andExpect(status().isNotFound());
	}

	private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder transferRequest(String key,
			String from, String to, String amount) {
		return post("/api/transfers")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body(from, to, amount));
	}

	private String body(String from, String to, String amount) {
		try {
			return objectMapper.writeValueAsString(Map.of(
					"fromAccountNumber", from,
					"toAccountNumber", to,
					"amount", new BigDecimal(amount)));
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private JsonNode json(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString());
	}

	private String newKey() {
		return "test-" + UUID.randomUUID();
	}

	private Account createAccount(String balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber("TST" + RUN_ID + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
		account.setHolderName("Transfer Test Holder");
		account.setBalance(new BigDecimal(balance));
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		createdAccountNumbers.add(account.getAccountNumber());
		return accountRepository.saveAndFlush(account);
	}

	private BigDecimal balanceOf(Account account) {
		return jdbcTemplate.queryForObject("SELECT balance FROM accounts WHERE id = ?", BigDecimal.class,
				account.getId());
	}

	private List<Transaction> transactionsBetween(Account from, Account to) {
		return transactionRepository.findAll().stream()
				.filter(t -> (t.getFromAccountId().equals(from.getId()) && t.getToAccountId().equals(to.getId()))
						|| (t.getFromAccountId().equals(to.getId()) && t.getToAccountId().equals(from.getId())))
				.toList();
	}

	private LedgerEntry entryFor(List<LedgerEntry> entries, UUID accountId) {
		return entries.stream().filter(e -> e.getAccountId().equals(accountId)).findFirst().orElseThrow();
	}

	private Object[] twiceArgs(Object[] args) {
		Object[] twice = new Object[args.length * 2];
		System.arraycopy(args, 0, twice, 0, args.length);
		System.arraycopy(args, 0, twice, args.length, args.length);
		return twice;
	}

}
