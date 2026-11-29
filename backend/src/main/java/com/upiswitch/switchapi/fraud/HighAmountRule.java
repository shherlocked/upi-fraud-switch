package com.upiswitch.switchapi.fraud;

import com.upiswitch.switchapi.transaction.Transaction;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Flags any transfer whose amount is at or above the configured high-value threshold. */
@Component
public class HighAmountRule implements FraudRule {

	public static final String RULE_CODE = "HIGH_AMOUNT";

	private final FraudProperties properties;

	public HighAmountRule(FraudProperties properties) {
		this.properties = properties;
	}

	@Override
	public Optional<FraudFlagResult> evaluate(Transaction txn) {
		BigDecimal threshold = properties.getHighAmount().getThreshold();
		if (txn.getAmount().compareTo(threshold) < 0) {
			return Optional.empty();
		}
		String reason = "Transfer amount " + txn.getAmount().setScale(2) + " meets or exceeds high-value threshold "
				+ threshold.setScale(2);
		return Optional.of(new FraudFlagResult(RULE_CODE, Severity.HIGH, reason));
	}

}
