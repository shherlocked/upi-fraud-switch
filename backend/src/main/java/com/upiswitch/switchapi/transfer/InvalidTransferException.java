package com.upiswitch.switchapi.transfer;

/** Thrown for a semantically invalid transfer body. Maps to HTTP 400. */
public class InvalidTransferException extends RuntimeException {

	public InvalidTransferException(String message) {
		super(message);
	}

}
