package com.upiswitch.switchapi.event;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;

/**
 * Test double that captures every published event instead of logging or sending it. {@code @Primary}
 * so tests that opt into it can inject it by type while it replaces whichever real publisher the
 * active profile would otherwise use.
 */
@TestComponent
@Primary
public class InMemoryEventPublisher implements EventPublisher {

	private final List<TransactionEvent> events = new CopyOnWriteArrayList<>();

	@Override
	public void publish(TransactionEvent event) {
		events.add(event);
	}

	public List<TransactionEvent> events() {
		return List.copyOf(events);
	}

	public List<TransactionEvent> eventsForTransaction(String transactionId) {
		return events.stream().filter(e -> e.transactionId().equals(transactionId)).toList();
	}

	public void clear() {
		events.clear();
	}

}
