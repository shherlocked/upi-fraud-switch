package com.upiswitch.switchapi.transfer;

/** Thrown when an idempotency key is reused for a transfer with different details. Maps to HTTP 409. */
public class IdempotencyConflictException extends RuntimeException {

	public IdempotencyConflictException(String message) {
		super(message);
	}

}
