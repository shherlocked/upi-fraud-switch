package com.upiswitch.switchapi.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.upiswitch.switchapi.transaction.Transaction;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class FraudEvaluationServiceTest {

	@SuppressWarnings("unchecked")
	private final FraudFlagRepository flagRepository = mock(FraudFlagRepository.class);

	private static final ApplicationEventPublisher NO_EVENTS = event -> {
	};

	private final Transaction txn = transaction("75000.00");

	@BeforeEach
	void resetRepository() {
		reset(flagRepository);
	}

	@Test
	void runsEveryRuleAndCollectsTheirFlags() {
		FraudEvaluationService service = service(new HighAmountRule(new FraudProperties()),
				new AlwaysFlaggingRule("SECOND_RULE"));

		assertThat(service.evaluate(txn)).extracting(FraudFlagResult::ruleCode)
				.containsExactly("HIGH_AMOUNT", "SECOND_RULE");
	}

	@Test
	void aFailingRuleIsSkippedAndDoesNotHideOtherFlags() {
		FraudEvaluationService service = service(new ThrowingRule(), new HighAmountRule(new FraudProperties()));

		assertThat(service.evaluate(txn)).extracting(FraudFlagResult::ruleCode).containsExactly("HIGH_AMOUNT");
	}

	@Test
	void savesFlagsForTheTransaction() {
		FraudEvaluationService service = service(new HighAmountRule(new FraudProperties()));

		List<FraudFlag> saved = service.evaluateAndSave(txn, "ACC_FROM", "ACC_TO");

		ArgumentCaptor<List<FraudFlag>> captor = ArgumentCaptor.forClass(List.class);
		verify(flagRepository).saveAll(captor.capture());
		assertThat(saved).hasSize(1);
		FraudFlag flag = captor.getValue().get(0);
		assertThat(flag.getTransactionId()).isEqualTo(txn.getId());
		assertThat(flag.getRuleCode()).isEqualTo("HIGH_AMOUNT");
		assertThat(flag.getSeverity()).isEqualTo(Severity.HIGH);
		assertThat(flag.getReason()).contains("75000.00");
		assertThat(flag.getCreatedAt()).isNotNull();
	}

	@Test
	void doesNotSaveAnythingWhenNoRuleFires() {
		FraudEvaluationService service = service();

		assertThat(service.evaluateAndSave(txn, "ACC_FROM", "ACC_TO")).isEmpty();
		verify(flagRepository, never()).saveAll(anyList());
	}

	@Test
	void doesNothingWhenFraudIsDisabled() {
		FraudProperties properties = new FraudProperties();
		properties.setEnabled(false);
		FraudEvaluationService service = new FraudEvaluationService(List.of(new ThrowingRule()), flagRepository,
				properties, NO_EVENTS);

		assertThat(service.evaluateAndSave(txn, "ACC_FROM", "ACC_TO")).isEmpty();
		verify(flagRepository, never()).saveAll(anyList());
	}

	private FraudEvaluationService service(FraudRule... rules) {
		return new FraudEvaluationService(List.of(rules), flagRepository, new FraudProperties(), NO_EVENTS);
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

	private static final class AlwaysFlaggingRule implements FraudRule {

		private final String code;

		private AlwaysFlaggingRule(String code) {
			this.code = code;
		}

		@Override
		public Optional<FraudFlagResult> evaluate(Transaction txn) {
			return Optional.of(new FraudFlagResult(code, Severity.LOW, "always"));
		}

	}

	private static final class ThrowingRule implements FraudRule {

		@Override
		public Optional<FraudFlagResult> evaluate(Transaction txn) {
			throw new IllegalStateException("rule bug");
		}

	}

}
