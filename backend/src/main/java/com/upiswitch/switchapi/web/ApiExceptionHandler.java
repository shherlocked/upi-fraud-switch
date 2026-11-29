package com.upiswitch.switchapi.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiExceptionHandler {

	@ExceptionHandler(ResponseStatusException.class)
	public ResponseEntity<ApiError> handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
		HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
		ApiError body = new ApiError(
				ex.getStatusCode().value(),
				status == null ? "ERROR" : status.getReasonPhrase(),
				ex.getReason(),
				request.getRequestURI(),
				OffsetDateTime.now());
		return ResponseEntity.status(ex.getStatusCode()).body(body);
	}

	public record ApiError(int status, String error, String message, String path, OffsetDateTime timestamp) {
	}

}
