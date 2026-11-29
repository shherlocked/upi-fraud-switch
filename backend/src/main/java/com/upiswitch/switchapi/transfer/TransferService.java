package com.upiswitch.switchapi.transfer;

import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import com.upiswitch.switchapi.event.TransactionCompletedEvent;
import com.upiswitch.switchapi.event.TransactionFailedEvent;
import com.upiswitch.switchapi.fraud.FraudEvaluationService;
import com.upiswitch.switchapi.ledger.LedgerEntry;
import com.upiswitch.switchapi.ledger.LedgerEntryRepository;
import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import com.upiswitch.switchapi.transaction.TransactionResponse;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransferService {

	private final AccountRepository accountRepository;

	private final TransactionRepository transactionRepository;

	private final LedgerEntryRepository ledgerEntryRepository;

	private final FraudEvaluationService fraudEvaluationService;

	private final ApplicationEventPublisher applicationEventPublisher;

	public TransferService(AccountRepository accountRepository, TransactionRepository transactionRepository,
			LedgerEntryRepository ledgerEntryRepository, FraudEvaluationService fraudEvaluationService,
			ApplicationEventPublisher applicationEventPublisher) {
		this.accountRepository = accountRepository;
		this.transactionRepository = transactionRepository;
		this.ledgerEntryRepository = ledgerEntryRepository;
		this.fraudEvaluationService = fraudEvaluationService;
		this.applicationEventPublisher = applicationEventPublisher;
	}

	@Transactional
	public TransferOutcome transfer(String idempotencyKey, TransferRequest request) {
		// Fast path: a previous attempt with this key already settled the request.
		TransferOutcome replay = replayIfSeen(idempotencyKey, request);
		if (replay != null) {
			return replay;
		}

		// Always lock in sorted order so two opposite transfers between the same accounts
		// cannot grab the rows in reverse order and deadlock each other.
		List<String> lockedNumbers = List.of(request.fromAccountNumber(), request.toAccountNumber()).stream()
				.sorted()
				.toList();
		Map<String, Account> locked = accountRepository.findAllByAccountNumberInForUpdate(lockedNumbers).stream()
				.collect(Collectors.toMap(Account::getAccountNumber, Function.identity()));

		Account from = locked.get(request.fromAccountNumber());
		Account to = locked.get(request.toAccountNumber());
		if (from == null || to == null) {
			String missing = from == null ? request.fromAccountNumber() : request.toAccountNumber();
			// An unknown account is rejected before any row is written, so no FAILED transfer is recorded.
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account " + missing + " not found");
		}
		requireActive(from);
		requireActive(to);

		if (from.getBalance().compareTo(request.amount()) < 0) {
			// Persist the FAILED record (no balances touched, no ledger rows) and return it
			// instead of throwing, so the controller can answer 422 without a rollback.
			Transaction failed = newTransaction(idempotencyKey, from, to, request.amount(), Transaction.Status.FAILED,
					"INSUFFICIENT_FUNDS");
			transactionRepository.saveAndFlush(failed);
			// The FAILED record is part of this (committed) transaction, so the event is emitted
			// too; the AFTER_COMMIT listener only publishes it once the commit succeeds.
			applicationEventPublisher.publishEvent(new TransactionFailedEvent(failed.getId().toString(),
					from.getAccountNumber(), to.getAccountNumber(), failed.getAmount(), failed.getFailureReason()));
			return new TransferOutcome(TransferOutcome.TransferStatus.INSUFFICIENT_FUNDS,
					TransactionResponse.of(failed, from.getAccountNumber(), to.getAccountNumber()));
		}

		from.setBalance(from.getBalance().subtract(request.amount()));
		to.setBalance(to.getBalance().add(request.amount()));

		Transaction transaction = newTransaction(idempotencyKey, from, to, request.amount(),
				Transaction.Status.COMPLETED, null);
		// Flush so a duplicate idempotency key from a racing request surfaces in this transaction.
		transactionRepository.saveAndFlush(transaction);

		saveLedgerEntry(transaction, from, LedgerEntry.Direction.DEBIT, request.amount(), from.getBalance());
		saveLedgerEntry(transaction, to, LedgerEntry.Direction.CREDIT, request.amount(), to.getBalance());

		// Same DB transaction as the money movement. FraudEvaluationService never throws, so a
		// faulty rule can only cost us a flag, never the transfer.
		fraudEvaluationService.evaluateAndSave(transaction, from.getAccountNumber(), to.getAccountNumber());

		applicationEventPublisher.publishEvent(new TransactionCompletedEvent(transaction.getId().toString(),
				from.getAccountNumber(), to.getAccountNumber(), transaction.getAmount()));

		return new TransferOutcome(TransferOutcome.TransferStatus.CREATED,
				TransactionResponse.of(transaction, from.getAccountNumber(), to.getAccountNumber()));
	}

	/**
	 * Non-transactional: used by the controller after a unique-constraint violation so the
	 * query runs in a fresh transaction and can see the winner's committed row.
	 */
	public TransferOutcome findReplay(String idempotencyKey, TransferRequest request,
			DataIntegrityViolationException cause) {
		return transactionRepository.findByIdempotencyKey(idempotencyKey)
				.map(existing -> toReplay(existing, request))
				.orElseThrow(() -> cause);
	}

	private TransferOutcome replayIfSeen(String idempotencyKey, TransferRequest request) {
		return transactionRepository.findByIdempotencyKey(idempotencyKey)
				.map(existing -> toReplay(existing, request))
				.orElse(null);
	}

	private TransferOutcome toReplay(Transaction existing, TransferRequest request) {
		boolean sameRequest = existing.getAmount().compareTo(request.amount()) == 0
				&& accountNumberOf(existing.getFromAccountId()).equals(request.fromAccountNumber())
				&& accountNumberOf(existing.getToAccountId()).equals(request.toAccountNumber());
		if (!sameRequest) {
			throw new IdempotencyConflictException(
					"Idempotency-Key was already used for a different transfer request");
		}
		return new TransferOutcome(TransferOutcome.TransferStatus.REPLAYED, TransactionResponse.of(existing,
				request.fromAccountNumber(), request.toAccountNumber()));
	}

	private String accountNumberOf(UUID accountId) {
		return accountRepository.findById(accountId)
				.map(Account::getAccountNumber)
				.orElseThrow(() -> new IllegalStateException("Account " + accountId + " vanished"));
	}

	private void requireActive(Account account) {
		if (!"ACTIVE".equals(account.getStatus())) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
					"Account " + account.getAccountNumber() + " is not active");
		}
	}

	private Transaction newTransaction(String idempotencyKey, Account from, Account to, BigDecimal amount,
			Transaction.Status status, String failureReason) {
		Transaction transaction = new Transaction();
		transaction.setId(UUID.randomUUID());
		transaction.setIdempotencyKey(idempotencyKey);
		transaction.setFromAccountId(from.getId());
		transaction.setToAccountId(to.getId());
		transaction.setAmount(amount);
		transaction.setStatus(status);
		transaction.setFailureReason(failureReason);
		// The column has a DB default, which Hibernate would not read back, so set it explicitly
		// to return the real creation time without a reload.
		transaction.setCreatedAt(OffsetDateTime.now());
		return transaction;
	}

	private void saveLedgerEntry(Transaction transaction, Account account, LedgerEntry.Direction direction,
			BigDecimal amount, BigDecimal balanceAfter) {
		LedgerEntry entry = new LedgerEntry();
		entry.setId(UUID.randomUUID());
		entry.setTransactionId(transaction.getId());
		entry.setAccountId(account.getId());
		entry.setDirection(direction);
		entry.setAmount(amount);
		entry.setBalanceAfter(balanceAfter.setScale(2));
		ledgerEntryRepository.save(entry);
	}

}
