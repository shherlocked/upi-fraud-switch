package com.upiswitch.switchapi.fraud;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** API view of a fraud flag with the transaction context an analyst needs to triage it. */
public record FraudFlagResponse(
		UUID id,
		UUID transactionId,
		String ruleCode,
		Severity severity,
		String reason,
		OffsetDateTime createdAt,
		String fromAccountNumber,
		String toAccountNumber,
		BigDecimal amount) {

	public static FraudFlagResponse of(FraudFlag flag, TransactionContext txn) {
		return new FraudFlagResponse(flag.getId(), flag.getTransactionId(), flag.getRuleCode(), flag.getSeverity(),
				flag.getReason(), flag.getCreatedAt(), txn.fromAccountNumber(), txn.toAccountNumber(), txn.amount());
	}

	public record TransactionContext(String fromAccountNumber, String toAccountNumber, BigDecimal amount) {
	}

}
