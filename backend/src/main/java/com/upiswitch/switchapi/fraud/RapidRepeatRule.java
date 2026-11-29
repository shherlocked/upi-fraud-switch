package com.upiswitch.switchapi.fraud;

import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Flags a sender that completes {@code maxTransfers} or more transfers within a short window,
 * the classic "smurfing" / rapid-succession pattern.
 */
@Component
public class RapidRepeatRule implements FraudRule {

	public static final String RULE_CODE = "RAPID_REPEAT";

	private final TransactionRepository transactionRepository;

	private final FraudProperties properties;

	public RapidRepeatRule(TransactionRepository transactionRepository, FraudProperties properties) {
		this.transactionRepository = transactionRepository;
		this.properties = properties;
	}

	@Override
	public Optional<FraudFlagResult> evaluate(Transaction txn) {
		int maxTransfers = properties.getRapidRepeat().getMaxTransfers();
		int windowSeconds = properties.getRapidRepeat().getWindowSeconds();
		// ISO_INSTANT is UTC, matching the timestamptz column, so the comparison is unambiguous.
		OffsetDateTime windowStart = txn.getCreatedAt().minusSeconds(windowSeconds);
		long count = transactionRepository.countCompletedBySenderSince(txn.getFromAccountId(), windowStart,
				txn.getCreatedAt());
		if (count < maxTransfers) {
			return Optional.empty();
		}
		String reason = "Sender completed " + count + " transfers in the last " + windowSeconds
				+ " seconds (threshold " + maxTransfers + ")";
		return Optional.of(new FraudFlagResult(RULE_CODE, Severity.MEDIUM, reason));
	}

}
