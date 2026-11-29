package com.upiswitch.switchapi.account;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

	private final AccountRepository accountRepository;

	public AccountController(AccountRepository accountRepository) {
		this.accountRepository = accountRepository;
	}

	@GetMapping
	public List<AccountResponse> getAllAccounts() {
		return accountRepository.findAll().stream().map(AccountResponse::from).toList();
	}

	@GetMapping("/{accountNumber}")
	public AccountResponse getAccount(@PathVariable String accountNumber) {
		return accountRepository.findByAccountNumber(accountNumber)
				.map(AccountResponse::from)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
						"Account " + accountNumber + " not found"));
	}

}
