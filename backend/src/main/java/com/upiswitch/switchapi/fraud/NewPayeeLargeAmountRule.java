package com.upiswitch.switchapi.fraud;

import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Flags a large transfer to a receiver the sender has never paid before, a common pattern in
 * authorised-push-payment scams (new "beneficiary" plus an unusually large amount).
 */
@Component
public class NewPayeeLargeAmountRule implements FraudRule {

	public static final String RULE_CODE = "NEW_PAYEE_LARGE_AMOUNT";

	private final TransactionRepository transactionRepository;

	private final FraudProperties properties;

	public NewPayeeLargeAmountRule(TransactionRepository transactionRepository, FraudProperties properties) {
		this.transactionRepository = transactionRepository;
		this.properties = properties;
	}

	@Override
	public Optional<FraudFlagResult> evaluate(Transaction txn) {
		BigDecimal threshold = properties.getNewPayeeLargeAmount().getThreshold();
		if (txn.getAmount().compareTo(threshold) < 0) {
			return Optional.empty();
		}
		boolean paidBefore = transactionRepository.existsByFromAccountIdAndToAccountIdAndStatusAndIdNot(
				txn.getFromAccountId(), txn.getToAccountId(), Transaction.Status.COMPLETED, txn.getId());
		if (paidBefore) {
			return Optional.empty();
		}
		String reason = "First transfer from sender to receiver with amount " + txn.getAmount().setScale(2)
				+ " meets or exceeds new-payee threshold " + threshold.setScale(2);
		return Optional.of(new FraudFlagResult(RULE_CODE, Severity.MEDIUM, reason));
	}

}
