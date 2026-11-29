package com.upiswitch.switchapi.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Replaces the capturing test publisher with one that always throws, proving a broken publisher
 * never affects the transfer itself.
 */
@TestConfiguration
public class ThrowingEventPublisherTestConfig {

	@Bean
	@Primary
	EventPublisher throwingEventPublisher() {
		return new EventPublisher() {

			@Override
			public void publish(TransactionEvent event) {
				throw new IllegalStateException("publisher down");
			}

			// Keep DEBUG logging off so the expected stack trace from the listener stays quiet.
			@Override
			public String toString() {
				return "ThrowingEventPublisher";
			}

		};
	}

}
