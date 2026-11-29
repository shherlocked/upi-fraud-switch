package com.upiswitch.switchapi.transfer;

import com.upiswitch.switchapi.transaction.TransactionResponse;

/**
 * Result of a transfer attempt. FAILED transfers are committed, so the controller maps this
 * to a status code instead of an exception rolling the transaction back.
 */
public record TransferOutcome(TransferStatus status, TransactionResponse transaction) {

	public enum TransferStatus {
		CREATED, REPLAYED, INSUFFICIENT_FUNDS
	}

}
