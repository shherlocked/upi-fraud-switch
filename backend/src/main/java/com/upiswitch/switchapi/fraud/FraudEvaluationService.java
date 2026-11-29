package com.upiswitch.switchapi.fraud;

import com.upiswitch.switchapi.event.FraudFlaggedEvent;
import com.upiswitch.switchapi.transaction.Transaction;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Runs every registered {@link FraudRule} against a completed transaction. A faulty rule is logged
 * and skipped so fraud flagging can never break the money movement it is observing.
 */
@Service
public class FraudEvaluationService {

	private static final Logger log = LoggerFactory.getLogger(FraudEvaluationService.class);

	private final List<FraudRule> rules;

	private final FraudFlagRepository fraudFlagRepository;

	private final FraudProperties properties;

	private final ApplicationEventPublisher applicationEventPublisher;

	public FraudEvaluationService(List<FraudRule> rules, FraudFlagRepository fraudFlagRepository,
			FraudProperties properties, ApplicationEventPublisher applicationEventPublisher) {
		this.rules = rules;
		this.fraudFlagRepository = fraudFlagRepository;
		this.properties = properties;
		this.applicationEventPublisher = applicationEventPublisher;
	}

	/**
	 * Evaluates the rules, saves the resulting flags and raises one event per flag. Returns the
	 * flags that were stored.
	 */
	public List<FraudFlag> evaluateAndSave(Transaction txn, String fromAccountNumber, String toAccountNumber) {
		List<FraudFlag> flags = evaluate(txn).stream()
				.map(result -> FraudFlag.of(txn.getId(), result))
				.toList();
		if (!flags.isEmpty()) {
			fraudFlagRepository.saveAll(flags);
			log.info("Recorded {} fraud flag(s) for transaction {}", flags.size(), txn.getId());
			for (FraudFlag flag : flags) {
				applicationEventPublisher.publishEvent(new FraudFlaggedEvent(txn.getId().toString(),
						fromAccountNumber, toAccountNumber, txn.getAmount(), flag.getRuleCode(),
						flag.getSeverity().name(), flag.getReason()));
			}
		}
		return flags;
	}

	/** Evaluates the rules without persisting anything. Never throws. */
	public List<FraudFlagResult> evaluate(Transaction txn) {
		if (!properties.isEnabled()) {
			return List.of();
		}
		List<FraudFlagResult> results = new ArrayList<>();
		for (FraudRule rule : rules) {
			try {
				rule.evaluate(txn).ifPresent(results::add);
			}
			catch (RuntimeException ex) {
				// A broken rule must not affect the transfer that triggered it.
				log.error("Fraud rule {} failed for transaction {}; ignoring it", ruleName(rule), txn.getId(), ex);
			}
		}
		return results;
	}

	private static String ruleName(FraudRule rule) {
		return rule.getClass().getSimpleName();
	}

}
