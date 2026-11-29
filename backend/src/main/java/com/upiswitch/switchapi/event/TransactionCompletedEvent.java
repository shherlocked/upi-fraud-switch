package com.upiswitch.switchapi.event;

import java.math.BigDecimal;

/** In-process event raised by the transfer service; never leaves the application. */
public record TransactionCompletedEvent(String transactionId, String fromAccountNumber, String toAccountNumber,
		BigDecimal amount) {
}
