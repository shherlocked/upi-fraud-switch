package com.upiswitch.switchapi.event;

import java.math.BigDecimal;

/** In-process event for a committed FAILED transfer (e.g. insufficient funds). */
public record TransactionFailedEvent(String transactionId, String fromAccountNumber, String toAccountNumber,
		BigDecimal amount, String failureReason) {
}
