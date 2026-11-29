package com.upiswitch.switchapi.fraud;

import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import com.upiswitch.switchapi.transaction.Transaction;
import com.upiswitch.switchapi.transaction.TransactionRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class FraudFlagQueryService {

	private static final Limit RECENT_LIMIT = Limit.of(50);

	private final FraudFlagRepository fraudFlagRepository;

	private final TransactionRepository transactionRepository;

	private final AccountRepository accountRepository;

	public FraudFlagQueryService(FraudFlagRepository fraudFlagRepository, TransactionRepository transactionRepository,
			AccountRepository accountRepository) {
		this.fraudFlagRepository = fraudFlagRepository;
		this.transactionRepository = transactionRepository;
		this.accountRepository = accountRepository;
	}

	@Transactional(readOnly = true)
	public List<FraudFlagResponse> recentFlags(Severity severity) {
		List<FraudFlag> flags = severity == null
				? fraudFlagRepository.findAllByOrderByCreatedAtDescIdDesc(RECENT_LIMIT)
				: fraudFlagRepository.findBySeverityOrderByCreatedAtDescIdDesc(severity, RECENT_LIMIT);
		return toResponses(flags);
	}

	@Transactional(readOnly = true)
	public List<FraudFlagResponse> flagsForTransaction(UUID transactionId) {
		// Distinguish "no flags" from "no such transaction", which is a 404 for callers.
		if (!transactionRepository.existsById(transactionId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction " + transactionId + " not found");
		}
		return toResponses(fraudFlagRepository.findByTransactionIdOrderByCreatedAtDescIdDesc(transactionId));
	}

	private List<FraudFlagResponse> toResponses(List<FraudFlag> flags) {
		if (flags.isEmpty()) {
			return List.of();
		}
		Set<UUID> transactionIds = flags.stream().map(FraudFlag::getTransactionId).collect(Collectors.toSet());
		Map<UUID, Transaction> transactions = transactionRepository.findAllByIdIn(transactionIds).stream()
				.collect(Collectors.toMap(Transaction::getId, Function.identity()));
		Set<UUID> accountIds = transactions.values().stream()
				.flatMap(t -> Stream.of(t.getFromAccountId(), t.getToAccountId()))
				.collect(Collectors.toSet());
		Map<UUID, String> accountNumbers = accountRepository.findAllById(accountIds).stream()
				.collect(Collectors.toMap(Account::getId, Account::getAccountNumber, (first, second) -> first));
		return flags.stream()
				.map(flag -> {
					Transaction txn = transactions.get(flag.getTransactionId());
					FraudFlagResponse.TransactionContext context = new FraudFlagResponse.TransactionContext(
							accountNumbers.get(txn.getFromAccountId()), accountNumbers.get(txn.getToAccountId()),
							txn.getAmount());
					return FraudFlagResponse.of(flag, context);
				})
				.toList();
	}

}
