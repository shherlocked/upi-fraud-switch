package com.upiswitch.switchapi.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.TopicName;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Publishes events to a Pub/Sub topic. Active only under the {@code gcp} profile so local runs and
 * tests never need GCP credentials. Publishing is asynchronous and any failure is logged rather
 * than thrown back into the transfer.
 */
@Component
@Profile("gcp")
public class PubSubEventPublisher implements EventPublisher {

	private static final Logger log = LoggerFactory.getLogger(PubSubEventPublisher.class);

	private final ObjectMapper objectMapper;

	private final TopicName topicName;

	private final Publisher publisher;

	private final AtomicInteger inFlight = new AtomicInteger();

	public PubSubEventPublisher(ObjectMapper objectMapper, PubSubProperties properties) {
		this.objectMapper = objectMapper;
		if (properties.getProjectId() == null || properties.getProjectId().isBlank()) {
			throw new IllegalStateException(
					"pubsub.project-id (env PUBSUB_PROJECT_ID or GOOGLE_CLOUD_PROJECT) must be set for the gcp profile");
		}
		this.topicName = TopicName.of(properties.getProjectId(), properties.getTopic());
		try {
			this.publisher = Publisher.newBuilder(topicName).build();
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not create Pub/Sub publisher for " + topicName, ex);
		}
		log.info("Publishing events to {}", topicName);
	}

	@Override
	public void publish(TransactionEvent event) {
		String payload;
		try {
			payload = objectMapper.writeValueAsString(event);
		}
		catch (JsonProcessingException ex) {
			log.error("Could not serialize {} event {}", event.eventType(), event.eventId(), ex);
			return;
		}

		PubsubMessage message = PubsubMessage.newBuilder()
				.setData(ByteString.copyFromUtf8(payload))
				.putAttributes("eventType", event.eventType().name())
				.build();

		// Track in-flight futures so shutdown can flush them instead of dropping events.
		inFlight.incrementAndGet();
		try {
			publisher.publish(message).addListener(() -> inFlight.decrementAndGet(), Runnable::run);
		}
		catch (RuntimeException ex) {
			inFlight.decrementAndGet();
			log.error("Failed to publish {} event {}", event.eventType(), event.eventId(), ex);
		}
	}

	@PreDestroy
	void shutdown() throws InterruptedException {
		try {
			if (inFlight.get() > 0 && !publisher.awaitTermination(10, TimeUnit.SECONDS)) {
				log.warn("Pub/Sub publisher did not flush {} in-flight event(s) before shutdown", inFlight.get());
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		finally {
			publisher.shutdown();
		}
	}

}
