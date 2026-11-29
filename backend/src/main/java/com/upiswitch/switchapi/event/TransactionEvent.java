package com.upiswitch.switchapi.event;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Flat, self-contained event for downstream consumers. It deliberately has no nested objects so
 * it can later be loaded straight into a BigQuery table.
 */
@JsonPropertyOrder({ "eventId", "eventType", "occurredAt", "transactionId", "fromAccountNumber", "toAccountNumber",
		"amount", "status", "failureReason", "ruleCode", "severity", "reason" })
public record TransactionEvent(
		String eventId,
		EventType eventType,
		String occurredAt,
		String transactionId,
		String fromAccountNumber,
		String toAccountNumber,
		@JsonSerialize(using = PlainAmountSerializer.class) BigDecimal amount,
		String status,
		String failureReason,
		String ruleCode,
		String severity,
		String reason) {

	public static TransactionEvent transaction(EventType eventType, String transactionId, String fromAccountNumber,
			String toAccountNumber, BigDecimal amount, String status, String failureReason) {
		return new TransactionEvent(UUID.randomUUID().toString(), eventType, now(), transactionId, fromAccountNumber,
				toAccountNumber, amount, status, failureReason, null, null, null);
	}

	public static TransactionEvent fraudFlagged(String transactionId, String fromAccountNumber,
			String toAccountNumber, BigDecimal amount, String status, String ruleCode, String severity,
			String reason) {
		return new TransactionEvent(UUID.randomUUID().toString(), EventType.FRAUD_FLAGGED, now(), transactionId,
				fromAccountNumber, toAccountNumber, amount, status, null, ruleCode, severity, reason);
	}

	/** ISO-8601 UTC timestamp, e.g. {@code 2026-11-29T08:16:28.123456Z}. */
	private static String now() {
		return OffsetDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
	}

	/** Writes the BigDecimal as a plain decimal so it never uses scientific notation. */
	public static class PlainAmountSerializer extends StdSerializer<BigDecimal> {

		public PlainAmountSerializer() {
			super(BigDecimal.class);
		}

		@Override
		public void serialize(BigDecimal value, JsonGenerator gen, SerializerProvider provider) throws IOException {
			gen.writeNumber((String) EventJson.plainAmount(value));
		}

	}

}
