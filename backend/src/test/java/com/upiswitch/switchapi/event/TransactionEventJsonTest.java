package com.upiswitch.switchapi.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

class TransactionEventJsonTest {

	private final ObjectMapper objectMapper = new ObjectMapper();

	@Test
	void amountIsPlainDecimalAndAllFieldsArePresent() throws Exception {
		// 1E+4 style values are exactly what BigDecimal can render in scientific notation.
		TransactionEvent event = TransactionEvent.transaction(EventType.TRANSACTION_FAILED,
				"e92e3ac7-bdf6-4fea-9e4a-fad43569c2b4", "ACC1001", "ACC1002", new BigDecimal("1E+4"),
				"FAILED", "INSUFFICIENT_FUNDS");

		String json = objectMapper.writeValueAsString(event);

		assertThat(json).contains("\"amount\":10000").doesNotContain("E+").doesNotContain("E4");
		JsonNode node = objectMapper.readTree(json);
		assertThat(node.get("amount").isNumber()).isTrue();
		assertThat(node.get("amount").asText()).isEqualTo("10000");

		Set<String> fields = StreamSupport
				.stream(((Iterable<String>) () -> node.fieldNames()).spliterator(), false)
				.collect(Collectors.toSet());
		assertThat(fields).containsExactlyInAnyOrder("eventId", "eventType", "occurredAt", "transactionId",
				"fromAccountNumber", "toAccountNumber", "amount", "status", "failureReason", "ruleCode",
				"severity", "reason");
	}

	@Test
	void occurredAtIsIsoUtcAndFraudFieldsCarryThrough() throws Exception {
		TransactionEvent event = TransactionEvent.fraudFlagged("txn-1", "ACC1003", "ACC1001",
				new BigDecimal("60000.00"), "COMPLETED", "HIGH_AMOUNT", "HIGH", "reason text");

		JsonNode node = objectMapper.readTree(objectMapper.writeValueAsString(event));

		assertThat(node.get("eventType").asText()).isEqualTo("FRAUD_FLAGGED");
		assertThat(node.get("amount").asText()).isEqualTo("60000.0");
		assertThat(node.get("ruleCode").asText()).isEqualTo("HIGH_AMOUNT");
		assertThat(node.get("severity").asText()).isEqualTo("HIGH");
		assertThat(node.get("reason").asText()).isEqualTo("reason text");
		assertThat(node.get("failureReason").isNull()).isTrue();
		String occurredAt = node.get("occurredAt").asText();
		assertThat(occurredAt).endsWith("Z");
		assertThat(OffsetDateTime.parse(occurredAt).getOffset().getTotalSeconds()).isZero();
	}

}
