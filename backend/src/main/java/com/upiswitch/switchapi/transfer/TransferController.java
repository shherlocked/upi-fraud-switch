package com.upiswitch.switchapi.transfer;

import com.upiswitch.switchapi.transaction.TransactionResponse;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transfers")
public class TransferController {

	private final TransferService transferService;

	public TransferController(TransferService transferService) {
		this.transferService = transferService;
	}

	@PostMapping
	public ResponseEntity<TransactionResponse> transfer(
			@RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
			@Valid @RequestBody TransferRequest request) {
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new MissingIdempotencyKeyException();
		}
		if (request.fromAccountNumber().equals(request.toAccountNumber())) {
			throw new InvalidTransferException("fromAccountNumber and toAccountNumber must differ");
		}

		TransferOutcome outcome;
		try {
			outcome = transferService.transfer(idempotencyKey, request);
		}
		catch (DataIntegrityViolationException ex) {
			// Two requests raced with the same key; the loser hits the unique constraint.
			// Look the winner up in a fresh transaction and replay its result.
			outcome = transferService.findReplay(idempotencyKey, request, ex);
		}

		HttpStatus status = switch (outcome.status()) {
			case CREATED -> HttpStatus.CREATED;
			case REPLAYED -> HttpStatus.OK;
			case INSUFFICIENT_FUNDS -> HttpStatus.UNPROCESSABLE_ENTITY;
		};
		return ResponseEntity.status(status).body(outcome.transaction());
	}

}
