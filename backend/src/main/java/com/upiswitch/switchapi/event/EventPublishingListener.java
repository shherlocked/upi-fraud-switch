package com.upiswitch.switchapi.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Converts in-process application events into {@link TransactionEvent}s and hands them to the
 * configured {@link EventPublisher}.
 *
 * <p>Trade-off: events are published only after the database commit, so rolled-back work never
 * leaks downstream. The cost is that a crash between the commit and the publish loses that event
 * permanently; a transactional outbox table (written in the same transaction, relayed by a
 * background publisher) would close that gap and is a possible future improvement.
 */
@Component
public class EventPublishingListener {

	private static final Logger log = LoggerFactory.getLogger(EventPublishingListener.class);

	private final EventPublisher eventPublisher;

	public EventPublishingListener(EventPublisher eventPublisher) {
		this.eventPublisher = eventPublisher;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onTransactionCompleted(TransactionCompletedEvent event) {
		publish(TransactionEvent.transaction(EventType.TRANSACTION_COMPLETED, event.transactionId(),
				event.fromAccountNumber(), event.toAccountNumber(), event.amount(), "COMPLETED", null));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onTransactionFailed(TransactionFailedEvent event) {
		publish(TransactionEvent.transaction(EventType.TRANSACTION_FAILED, event.transactionId(),
				event.fromAccountNumber(), event.toAccountNumber(), event.amount(), "FAILED",
				event.failureReason()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onFraudFlagged(FraudFlaggedEvent event) {
		publish(TransactionEvent.fraudFlagged(event.transactionId(), event.fromAccountNumber(),
				event.toAccountNumber(), event.amount(), "COMPLETED", event.ruleCode(), event.severity(),
				event.reason()));
	}

	/** Publishing is best effort: an exception here is logged and swallowed. */
	private void publish(TransactionEvent event) {
		try {
			eventPublisher.publish(event);
		}
		catch (RuntimeException ex) {
			log.error("Failed to publish {} event {} for transaction {}", event.eventType(), event.eventId(),
					event.transactionId(), ex);
		}
	}

}
