package com.upiswitch.switchapi.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Proves that a rule throwing an exception is contained: the transfer still completes with 201
 * and the healthy rules still run. Uses its own failing rule bean alongside the real ones.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BrokenFraudRuleTest {

	private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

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

	@AfterEach
	void cleanUp() {
		String mine = "SELECT id FROM accounts WHERE account_number LIKE 'BRK" + RUN_ID + "%'";
		String transactions = "SELECT id FROM transactions WHERE from_account_id IN (" + mine
				+ ") OR to_account_id IN (" + mine + ")";
		jdbcTemplate.update("DELETE FROM fraud_flags WHERE transaction_id IN (" + transactions + ")");
		jdbcTemplate.update("DELETE FROM ledger_entries WHERE transaction_id IN (" + transactions + ")");
		jdbcTemplate.update("DELETE FROM transactions WHERE id IN (" + transactions + ")");
		jdbcTemplate.update("DELETE FROM accounts WHERE account_number LIKE 'BRK" + RUN_ID + "%'");
	}

	@Test
	void aThrowingRuleDoesNotBreakTheTransfer() throws Exception {
		Account sender = createAccount("200000.00");
		Account receiver = createAccount("0.00");

		String body = objectMapper.writeValueAsString(Map.of(
				"fromAccountNumber", sender.getAccountNumber(),
				"toAccountNumber", receiver.getAccountNumber(),
				"amount", new BigDecimal("60000.00")));
		String response = mockMvc
				.perform(post("/api/transfers")
						.header("Idempotency-Key", "broken-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(body))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andReturn()
				.getResponse()
				.getContentAsString();

		UUID transactionId = UUID.fromString(objectMapper.readTree(response).get("transactionId").asText());

		String status = jdbcTemplate.queryForObject("SELECT status FROM transactions WHERE id = ?", String.class,
				transactionId);
		assertThat(status).isEqualTo("COMPLETED");

		assertThat(fraudFlagRepository.findByTransactionIdOrderByCreatedAtDescIdDesc(transactionId))
				.extracting(FraudFlag::getRuleCode)
				.contains("HIGH_AMOUNT")
				.doesNotContain("BROKEN_RULE");
	}

	private Account createAccount(String balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber("BRK" + RUN_ID + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
		account.setHolderName("Broken Rule Holder");
		account.setBalance(new BigDecimal(balance));
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		return accountRepository.saveAndFlush(account);
	}

	@TestConfiguration
	static class FailingRuleConfig {

		@Bean
		FraudRule brokenRule() {
			return txn -> {
				throw new IllegalStateException("simulated rule bug");
			};
		}

	}

}
