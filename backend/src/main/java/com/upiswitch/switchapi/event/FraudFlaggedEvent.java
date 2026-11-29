package com.upiswitch.switchapi.event;

import java.math.BigDecimal;

/** In-process event for one stored fraud flag. */
public record FraudFlaggedEvent(String transactionId, String fromAccountNumber, String toAccountNumber,
		BigDecimal amount, String ruleCode, String severity, String reason) {
}
