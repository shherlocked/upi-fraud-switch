package com.upiswitch.switchapi.account;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AccountController.class)
class AccountControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private AccountRepository accountRepository;

	@Test
	void returnsAccountForKnownAccountNumber() throws Exception {
		Account account = new Account();
		UUID id = UUID.randomUUID();
		account.setId(id);
		account.setAccountNumber("ACC1001");
		account.setHolderName("Aarav Sharma");
		account.setBalance(new BigDecimal("50000.00"));
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		given(accountRepository.findByAccountNumber("ACC1001")).willReturn(Optional.of(account));

		mockMvc.perform(get("/api/accounts/ACC1001"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(id.toString()))
				.andExpect(jsonPath("$.accountNumber").value("ACC1001"))
				.andExpect(jsonPath("$.holderName").value("Aarav Sharma"))
				.andExpect(jsonPath("$.balance").value(50000.00))
				.andExpect(jsonPath("$.currency").value("INR"))
				.andExpect(jsonPath("$.status").value("ACTIVE"));
	}

	@Test
	void returns404WithJsonErrorForUnknownAccount() throws Exception {
		given(accountRepository.findByAccountNumber("ACC9999")).willReturn(Optional.empty());

		mockMvc.perform(get("/api/accounts/ACC9999"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.status").value(404))
				.andExpect(jsonPath("$.error").value("Not Found"))
				.andExpect(jsonPath("$.message").value("Account ACC9999 not found"))
				.andExpect(jsonPath("$.path").value("/api/accounts/ACC9999"));
	}

}
