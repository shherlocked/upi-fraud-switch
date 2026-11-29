package com.upiswitch.switchapi.fraud;

public record FraudFlagResult(String ruleCode, Severity severity, String reason) {
}
