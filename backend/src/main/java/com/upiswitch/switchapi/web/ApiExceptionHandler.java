package com.upiswitch.switchapi.web;

import com.upiswitch.switchapi.transfer.IdempotencyConflictException;
import com.upiswitch.switchapi.transfer.InvalidTransferException;
import com.upiswitch.switchapi.transfer.MissingIdempotencyKeyException;
import java.time.OffsetDateTime;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

/** Maps exceptions to a consistent JSON error body without leaking stack traces. */
@RestControllerAdvice
public class ApiExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@ExceptionHandler(ResponseStatusException.class)
	public ResponseEntity<ApiError> handleResponseStatus(ResponseStatusException ex) {
		HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
		return build(ex.getStatusCode().value(), status == null ? "ERROR" : status.getReasonPhrase(), ex.getReason());
	}

	@ExceptionHandler(MissingIdempotencyKeyException.class)
	public ResponseEntity<ApiError> handleMissingIdempotencyKey(MissingIdempotencyKeyException ex) {
		return badRequest(ex.getMessage());
	}

	@ExceptionHandler({ InvalidTransferException.class, MethodArgumentTypeMismatchException.class,
			HttpMessageNotReadableException.class })
	public ResponseEntity<ApiError> handleBadRequest(Exception ex) {
		return badRequest(ex instanceof InvalidTransferException ? ex.getMessage() : "Malformed or invalid request");
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex) {
		String message = ex.getBindingResult().getFieldErrors().stream()
				.map(error -> error.getField() + " " + error.getDefaultMessage())
				.sorted()
				.collect(Collectors.joining("; "));
		return badRequest(message.isBlank() ? "Validation failed" : message);
	}

	@ExceptionHandler(MissingRequestHeaderException.class)
	public ResponseEntity<ApiError> handleMissingHeader(MissingRequestHeaderException ex) {
		return badRequest("Required header '" + ex.getHeaderName() + "' is missing");
	}

	@ExceptionHandler(IdempotencyConflictException.class)
	public ResponseEntity<ApiError> handleIdempotencyConflict(IdempotencyConflictException ex) {
		return build(HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(), ex.getMessage());
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	public ResponseEntity<ApiError> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
		log.warn("Data integrity violation: {}", ex.getMostSpecificCause().getMessage());
		return build(HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(),
				"The request conflicts with the current state of the data");
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiError> handleUnexpected(Exception ex) {
		log.error("Unhandled exception", ex);
		return build(HttpStatus.INTERNAL_SERVER_ERROR.value(), HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase(),
				"Unexpected server error");
	}

	private ResponseEntity<ApiError> badRequest(String message) {
		return build(HttpStatus.BAD_REQUEST.value(), HttpStatus.BAD_REQUEST.getReasonPhrase(), message);
	}

	private ResponseEntity<ApiError> build(int status, String error, String message) {
		return ResponseEntity.status(status).body(new ApiError(error, message, OffsetDateTime.now()));
	}

	public record ApiError(String error, String message, OffsetDateTime timestamp) {
	}

}
