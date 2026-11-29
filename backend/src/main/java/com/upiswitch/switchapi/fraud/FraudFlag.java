package com.upiswitch.switchapi.fraud;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "fraud_flags")
public class FraudFlag {

	@Id
	private UUID id;

	@Column(name = "transaction_id", nullable = false)
	private UUID transactionId;

	@Column(name = "rule_code", nullable = false)
	private String ruleCode;

	@Enumerated(EnumType.STRING)
	@Column(name = "severity", nullable = false)
	private Severity severity;

	@Column(name = "reason", nullable = false)
	private String reason;

	@Column(name = "created_at", nullable = false, updatable = false)
	private OffsetDateTime createdAt;

	public FraudFlag() {
	}

	public static FraudFlag of(UUID transactionId, FraudFlagResult result) {
		FraudFlag flag = new FraudFlag();
		flag.setId(UUID.randomUUID());
		flag.setTransactionId(transactionId);
		flag.setRuleCode(result.ruleCode());
		flag.setSeverity(result.severity());
		flag.setReason(result.reason());
		// Set explicitly (instead of relying on the column default) so the value is known
		// without reloading the row after insert.
		flag.setCreatedAt(OffsetDateTime.now());
		return flag;
	}

	public UUID getId() {
		return id;
	}

	public void setId(UUID id) {
		this.id = id;
	}

	public UUID getTransactionId() {
		return transactionId;
	}

	public void setTransactionId(UUID transactionId) {
		this.transactionId = transactionId;
	}

	public String getRuleCode() {
		return ruleCode;
	}

	public void setRuleCode(String ruleCode) {
		this.ruleCode = ruleCode;
	}

	public Severity getSeverity() {
		return severity;
	}

	public void setSeverity(Severity severity) {
		this.severity = severity;
	}

	public String getReason() {
		return reason;
	}

	public void setReason(String reason) {
		this.reason = reason;
	}

	public OffsetDateTime getCreatedAt() {
		return createdAt;
	}

	public void setCreatedAt(OffsetDateTime createdAt) {
		this.createdAt = createdAt;
	}

}
