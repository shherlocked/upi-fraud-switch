package com.upiswitch.switchapi.fraud;

import com.upiswitch.switchapi.transaction.Transaction;
import java.util.Optional;

/**
 * One fraud rule. Implementations are Spring beans; {@link FraudEvaluationService} discovers
 * them automatically, so adding a rule is just adding a new implementing class.
 */
public interface FraudRule {

	Optional<FraudFlagResult> evaluate(Transaction txn);

}
