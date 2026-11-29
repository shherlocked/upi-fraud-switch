package com.upiswitch.switchapi.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The configured publisher throws on every publish; the AFTER_COMMIT listener must swallow that
 * and the transfer must still commit and return 201. Uses its own uniquely named accounts.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ThrowingEventPublisherTestConfig.class)
class ThrowingEventPublisherApiTest {

	private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

	private static final String MY_ACCOUNTS = "SELECT id FROM accounts WHERE account_number LIKE 'THR" + RUN_ID + "%'";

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
	private JdbcTemplate jdbcTemplate;

	private final List<String> createdAccountNumbers = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		jdbcTemplate.update("DELETE FROM fraud_flags WHERE transaction_id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM ledger_entries WHERE transaction_id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM transactions WHERE id IN (" + MY_TRANSACTIONS + ")");
		jdbcTemplate.update("DELETE FROM accounts WHERE account_number LIKE 'THR" + RUN_ID + "%'");
	}

	@Test
	void publisherFailureNeitherFailsNorRollsBackTheTransfer() throws Exception {
		Account sender = createAccount("1000.00");
		Account receiver = createAccount("0.00");

		MvcResult result = mockMvc.perform(post("/api/transfers")
						.header("Idempotency-Key", "thr-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(Map.of(
								"fromAccountNumber", sender.getAccountNumber(),
								"toAccountNumber", receiver.getAccountNumber(),
								"amount", new BigDecimal("250.00")))))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andReturn();

		JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
		UUID transactionId = UUID.fromString(body.get("transactionId").asText());
		Transaction saved = transactionRepository.findById(transactionId).orElseThrow();
		assertThat(saved.getStatus()).isEqualTo(Transaction.Status.COMPLETED);
		assertThat(accountRepository.findById(sender.getId()).orElseThrow().getBalance())
				.isEqualByComparingTo("750.00");
		assertThat(accountRepository.findById(receiver.getId()).orElseThrow().getBalance())
				.isEqualByComparingTo("250.00");
	}

	private Account createAccount(String balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber("THR" + RUN_ID + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
		account.setHolderName("Throwing Publisher Holder");
		account.setBalance(new BigDecimal(balance));
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		createdAccountNumbers.add(account.getAccountNumber());
		return accountRepository.saveAndFlush(account);
	}

}
