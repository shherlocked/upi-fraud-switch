package com.upiswitch.switchapi.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import com.upiswitch.switchapi.transaction.Transaction;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HighAmountRuleTest {

	private final HighAmountRule rule = new HighAmountRule(new FraudProperties());

	@Test
	void flagsAmountAboveThresholdAsHigh() {
		var result = rule.evaluate(transaction("75000.00")).orElseThrow();

		assertThat(result.ruleCode()).isEqualTo("HIGH_AMOUNT");
		assertThat(result.severity()).isEqualTo(Severity.HIGH);
		assertThat(result.reason()).contains("75000.00").contains("50000.00");
	}

	@Test
	void flagsAmountExactlyAtThreshold() {
		assertThat(rule.evaluate(transaction("50000.00"))).isPresent();
	}

	@Test
	void doesNotFlagAmountBelowThreshold() {
		assertThat(rule.evaluate(transaction("49999.99"))).isEmpty();
	}

	@Test
	void thresholdIsReadFromConfiguration() {
		FraudProperties properties = new FraudProperties();
		properties.getHighAmount().setThreshold(new BigDecimal("100.00"));
		HighAmountRule configured = new HighAmountRule(properties);

		assertThat(configured.evaluate(transaction("100.00"))).isPresent();
		assertThat(configured.evaluate(transaction("99.99"))).isEmpty();
	}

	private Transaction transaction(String amount) {
		Transaction txn = new Transaction();
		txn.setId(UUID.randomUUID());
		txn.setFromAccountId(UUID.randomUUID());
		txn.setToAccountId(UUID.randomUUID());
		txn.setAmount(new BigDecimal(amount));
		txn.setStatus(Transaction.Status.COMPLETED);
		txn.setCreatedAt(OffsetDateTime.parse("2026-11-29T10:00:00Z"));
		return txn;
	}

}
