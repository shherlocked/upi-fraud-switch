package com.upiswitch.switchapi.account;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AccountResponse(
		UUID id,
		String accountNumber,
		String holderName,
		BigDecimal balance,
		String currency,
		String status,
		OffsetDateTime createdAt) {

	public static AccountResponse from(Account account) {
		return new AccountResponse(
				account.getId(),
				account.getAccountNumber(),
				account.getHolderName(),
				account.getBalance(),
				account.getCurrency(),
				account.getStatus(),
				account.getCreatedAt());
	}

}
