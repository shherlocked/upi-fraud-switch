package com.upiswitch.switchapi.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class AccountRepositoryTest {

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private EntityManager entityManager;

	@Test
	void savesAndLoadsAnAccount() {
		Account saved = accountRepository.saveAndFlush(newAccount("ACC9001", new BigDecimal("1234.56")));
		entityManager.clear();

		Optional<Account> loaded = accountRepository.findById(saved.getId());

		assertThat(loaded).isPresent();
		assertThat(loaded.get().getAccountNumber()).isEqualTo("ACC9001");
		assertThat(loaded.get().getBalance()).isEqualByComparingTo("1234.56");
		assertThat(loaded.get().getCurrency()).isEqualTo("INR");
		assertThat(loaded.get().getStatus()).isEqualTo("ACTIVE");
		assertThat(loaded.get().getVersion()).isZero();
		assertThat(loaded.get().getCreatedAt()).isNotNull();
	}

	@Test
	void rejectsNegativeBalance() {
		assertThatThrownBy(() -> accountRepository.saveAndFlush(newAccount("ACC9002", new BigDecimal("-1.00"))))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	private Account newAccount(String accountNumber, BigDecimal balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber(accountNumber);
		account.setHolderName("Test Holder");
		account.setBalance(balance);
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		return account;
	}

}
