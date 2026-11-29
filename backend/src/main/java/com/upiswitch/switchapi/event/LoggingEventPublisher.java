package com.upiswitch.switchapi.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Default publisher: writes each event as one line of JSON at INFO, which is enough for local
 * development and Cloud Logging. Replaced by the Pub/Sub publisher under the {@code gcp} profile.
 */
@Component
@Profile("!gcp")
public class LoggingEventPublisher implements EventPublisher {

	private static final Logger log = LoggerFactory.getLogger(LoggingEventPublisher.class);

	private final ObjectMapper objectMapper;

	public LoggingEventPublisher(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	@Override
	public void publish(TransactionEvent event) {
		try {
			log.info("event {}", objectMapper.writeValueAsString(event));
		}
		catch (JsonProcessingException ex) {
			// Never let event handling fail a transfer: log what we can and carry on.
			log.error("Could not serialize {} event {}", event.eventType(), event.eventId(), ex);
		}
	}

}
