package com.upiswitch.switchapi.transfer;

/** Thrown when the Idempotency-Key header is absent or blank. Maps to HTTP 400. */
public class MissingIdempotencyKeyException extends RuntimeException {

	public MissingIdempotencyKeyException() {
		super("Idempotency-Key header is required and must not be blank");
	}

}
