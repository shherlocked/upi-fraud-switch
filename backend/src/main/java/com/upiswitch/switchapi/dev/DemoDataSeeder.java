package com.upiswitch.switchapi.dev;

import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opt-in demo data for the cloud deployment. Only runs when {@code SEED_DEMO_DATA=true} (default
 * off) and only inserts the five demo accounts when the accounts table is empty, so it never
 * touches real data. Not tied to the {@code dev} profile.
 */
@Component
@ConditionalOnProperty(name = "seed.demo-data", havingValue = "true")
public class DemoDataSeeder implements CommandLineRunner {

	private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

	private final AccountRepository accountRepository;

	public DemoDataSeeder(AccountRepository accountRepository) {
		this.accountRepository = accountRepository;
	}

	@Override
	@Transactional
	public void run(String... args) {
		if (accountRepository.count() > 0) {
			return;
		}

		List<Account> accounts = List.of(
				account("ACC1001", "Aarav Sharma", new BigDecimal("50000.00")),
				account("ACC1002", "Diya Patel", new BigDecimal("75000.50")),
				account("ACC1003", "Rohan Verma", new BigDecimal("125000.00")),
				account("ACC1004", "Ananya Iyer", new BigDecimal("250000.00")),
				account("ACC1005", "Kabir Nair", new BigDecimal("10000.25")));

		accountRepository.saveAll(accounts);
		log.info("Seeded {} demo accounts (SEED_DEMO_DATA=true)", accounts.size());
	}

	private Account account(String accountNumber, String holderName, BigDecimal balance) {
		Account account = new Account();
		account.setId(UUID.randomUUID());
		account.setAccountNumber(accountNumber);
		account.setHolderName(holderName);
		account.setBalance(balance);
		account.setCurrency("INR");
		account.setStatus("ACTIVE");
		return account;
	}

}
