package com.upiswitch.switchapi.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RapidRepeatRuleTest {

	private static final OffsetDateTime CREATED_AT = OffsetDateTime.parse("2026-11-29T10:00:00Z");

	private final TransactionRepository repository = mock(TransactionRepository.class);

	private final RapidRepeatRule rule = new RapidRepeatRule(repository, new FraudProperties());

	private final Transaction txn = transaction("500.00");

	@Test
	void flagsWhenSenderReachesTransferCountWithinWindow() {
		when(repository.countCompletedBySenderSince(any(), any(), any())).thenReturn(5L);

		var result = rule.evaluate(txn).orElseThrow();

		assertThat(result.ruleCode()).isEqualTo("RAPID_REPEAT");
		assertThat(result.severity()).isEqualTo(Severity.MEDIUM);
		assertThat(result.reason()).contains("5").contains("120");
	}

	@Test
	void flagsWhenSenderExceedsTransferCountWithinWindow() {
		when(repository.countCompletedBySenderSince(any(), any(), any())).thenReturn(9L);

		assertThat(rule.evaluate(txn)).isPresent();
	}

	@Test
	void doesNotFlagOneTransferBelowCount() {
		when(repository.countCompletedBySenderSince(any(), any(), any())).thenReturn(4L);

		assertThat(rule.evaluate(txn)).isEmpty();
	}

	@Test
	void usesConfiguredCountAndWindow() {
		FraudProperties properties = new FraudProperties();
		properties.getRapidRepeat().setMaxTransfers(2);
		properties.getRapidRepeat().setWindowSeconds(30);
		RapidRepeatRule configured = new RapidRepeatRule(repository, properties);
		when(repository.countCompletedBySenderSince(eq(txn.getFromAccountId()),
				eq(CREATED_AT.minusSeconds(30)), eq(CREATED_AT))).thenReturn(2L);

		assertThat(configured.evaluate(txn)).isPresent();
	}

	private Transaction transaction(String amount) {
		Transaction t = new Transaction();
		t.setId(UUID.randomUUID());
		t.setFromAccountId(UUID.randomUUID());
		t.setToAccountId(UUID.randomUUID());
		t.setAmount(new BigDecimal(amount));
		t.setStatus(Transaction.Status.COMPLETED);
		t.setCreatedAt(CREATED_AT);
		return t;
	}

}
