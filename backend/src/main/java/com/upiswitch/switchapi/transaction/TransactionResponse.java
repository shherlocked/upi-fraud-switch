package com.upiswitch.switchapi.transaction;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TransactionResponse(
		UUID transactionId,
		String status,
		String fromAccountNumber,
		String toAccountNumber,
		BigDecimal amount,
		String failureReason,
		OffsetDateTime createdAt) {

	public static TransactionResponse of(Transaction transaction, String fromAccountNumber, String toAccountNumber) {
		return new TransactionResponse(
				transaction.getId(),
				transaction.getStatus().name(),
				fromAccountNumber,
				toAccountNumber,
				transaction.getAmount(),
				transaction.getFailureReason(),
				transaction.getCreatedAt());
	}

}
