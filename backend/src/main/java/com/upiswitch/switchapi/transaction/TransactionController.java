package com.upiswitch.switchapi.transaction;

import com.upiswitch.switchapi.fraud.FraudFlagQueryService;
import com.upiswitch.switchapi.fraud.FraudFlagResponse;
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

	private final FraudFlagQueryService fraudFlagQueryService;

	public TransactionController(TransactionService transactionService, FraudFlagQueryService fraudFlagQueryService) {
		this.transactionService = transactionService;
		this.fraudFlagQueryService = fraudFlagQueryService;
	}

	@GetMapping
	public List<TransactionResponse> getRecentTransactions() {
		return transactionService.recentTransactions();
	}

	@GetMapping("/{id}")
	public TransactionResponse getTransaction(@PathVariable UUID id) {
		return transactionService.getTransaction(id);
	}

	@GetMapping("/{id}/flags")
	public List<FraudFlagResponse> getFlagsForTransaction(@PathVariable UUID id) {
		return fraudFlagQueryService.flagsForTransaction(id);
	}

}
