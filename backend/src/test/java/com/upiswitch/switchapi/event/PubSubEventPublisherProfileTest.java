package com.upiswitch.switchapi.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

class PubSubEventPublisherProfileTest {

	@Test
	void pubSubPublisherIsOnlyCreatedWithTheGcpProfile() {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.getEnvironment().setDefaultProfiles("dev");
			context.register(PubSubEventPublisher.class, PubSubProperties.class);
			context.registerBean(ObjectMapper.class);
			context.refresh();

			assertThat(context.getBeansOfType(PubSubEventPublisher.class)).isEmpty();
		}
	}

	@Test
	void pubSubPublisherRefusesToStartWithoutAProjectId() {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.getEnvironment().getPropertySources()
					.addFirst(new MapPropertySource("test", Map.of(
							"spring.profiles.active", "gcp",
							"pubsub.project-id", "")));
			context.register(PubSubEventPublisher.class, PubSubProperties.class);
			context.registerBean(ObjectMapper.class);

			org.assertj.core.api.Assertions.assertThatThrownBy(context::refresh)
					.hasRootCauseInstanceOf(IllegalStateException.class)
					.hasStackTraceContaining("pubsub.project-id");
		}
	}

	@Test
	void pubSubPropertiesDefaultToTheTransactionEventsTopic() {
		PubSubProperties properties = new PubSubProperties();
		assertThat(properties.getTopic()).isEqualTo("transaction-events");
		assertThat(properties.getProjectId()).isNull();
	}

	@Test
	void eventSerializesAsPlainDecimalJson() throws Exception {
		String json = new ObjectMapper().writeValueAsString(TransactionEvent.fraudFlagged("t", "A", "B",
				new BigDecimal("60000.00"), "COMPLETED", "HIGH_AMOUNT", "HIGH", "r"));
		assertThat(json).contains("\"amount\":60000.0").doesNotContain("E+");
	}

}
