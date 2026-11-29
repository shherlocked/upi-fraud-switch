package com.upiswitch.switchapi.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NewPayeeLargeAmountRuleTest {

	private final TransactionRepository repository = mock(TransactionRepository.class);

	private final NewPayeeLargeAmountRule rule = new NewPayeeLargeAmountRule(repository, new FraudProperties());

	private final Transaction txn = transaction("25000.00");

	@Test
	void flagsLargeFirstTimePaymentToNewPayee() {
		when(repository.existsByFromAccountIdAndToAccountIdAndStatusAndIdNot(any(), any(), any(), any()))
				.thenReturn(false);

		var result = rule.evaluate(txn).orElseThrow();

		assertThat(result.ruleCode()).isEqualTo("NEW_PAYEE_LARGE_AMOUNT");
		assertThat(result.severity()).isEqualTo(Severity.MEDIUM);
		assertThat(result.reason()).contains("25000.00").contains("10000.00");
	}

	@Test
	void flagsAmountExactlyAtThresholdForNewPayee() {
		when(repository.existsByFromAccountIdAndToAccountIdAndStatusAndIdNot(any(), any(), any(), any()))
				.thenReturn(false);

		assertThat(rule.evaluate(transaction("10000.00"))).isPresent();
	}

	@Test
	void doesNotFlagAmountBelowThreshold() {
		assertThat(rule.evaluate(transaction("9999.99"))).isEmpty();
	}

	@Test
	void doesNotFlagKnownPayeeEvenWhenLarge() {
		when(repository.existsByFromAccountIdAndToAccountIdAndStatusAndIdNot(any(), any(), any(), any()))
				.thenReturn(true);

		assertThat(rule.evaluate(txn)).isEmpty();
	}

	private Transaction transaction(String amount) {
		Transaction t = new Transaction();
		t.setId(UUID.randomUUID());
		t.setFromAccountId(UUID.randomUUID());
		t.setToAccountId(UUID.randomUUID());
		t.setAmount(new BigDecimal(amount));
		t.setStatus(Transaction.Status.COMPLETED);
		t.setCreatedAt(OffsetDateTime.parse("2026-11-29T10:00:00Z"));
		return t;
	}

}
