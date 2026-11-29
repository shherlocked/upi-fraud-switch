package com.upiswitch.switchapi.event;

/**
 * Destination for transaction and fraud events. Implementations must never throw: a failed
 * publish may lose an event but must never affect the transfer that produced it.
 */
public interface EventPublisher {

	void publish(TransactionEvent event);

}
