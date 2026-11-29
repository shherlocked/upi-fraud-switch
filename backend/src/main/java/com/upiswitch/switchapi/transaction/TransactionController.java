package com.upiswitch.switchapi.transaction;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

	private final TransactionService transactionService;

	public TransactionController(TransactionService transactionService) {
		this.transactionService = transactionService;
	}

	@GetMapping
	public List<TransactionResponse> getRecentTransactions() {
		return transactionService.recentTransactions();
	}

	@GetMapping("/{id}")
	public TransactionResponse getTransaction(@PathVariable UUID id) {
		return transactionService.getTransaction(id);
	}

}
