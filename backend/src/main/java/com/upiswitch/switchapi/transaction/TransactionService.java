package com.upiswitch.switchapi.transaction;

import com.upiswitch.switchapi.account.Account;
import com.upiswitch.switchapi.account.AccountRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransactionService {

	// Keeps response order when several transactions share the same timestamp.
	private static final Comparator<Transaction> NEWEST_FIRST = Comparator
			.comparing(Transaction::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
			.thenComparing(Transaction::getId, Comparator.reverseOrder());

	private final TransactionRepository transactionRepository;

	private final AccountRepository accountRepository;

	public TransactionService(TransactionRepository transactionRepository, AccountRepository accountRepository) {
		this.transactionRepository = transactionRepository;
		this.accountRepository = accountRepository;
	}

	@Transactional(readOnly = true)
	public List<TransactionResponse> recentTransactions() {
		return toResponses(transactionRepository.findTop50ByOrderByCreatedAtDescIdDesc().stream()
				.sorted(NEWEST_FIRST)
				.toList());
	}

	@Transactional(readOnly = true)
	public TransactionResponse getTransaction(UUID id) {
		Transaction transaction = transactionRepository.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction " + id + " not found"));
		return toResponses(List.of(transaction)).get(0);
	}

	private List<TransactionResponse> toResponses(List<Transaction> transactions) {
		Set<UUID> accountIds = transactions.stream()
				.flatMap(t -> Stream.of(t.getFromAccountId(), t.getToAccountId()))
				.collect(Collectors.toSet());
		Map<UUID, String> accountNumbers = accountRepository.findAllById(accountIds).stream()
				.collect(Collectors.toMap(Account::getId, Account::getAccountNumber, (first, second) -> first));
		return transactions.stream()
				.map(t -> TransactionResponse.of(t, accountNumbers.get(t.getFromAccountId()),
						accountNumbers.get(t.getToAccountId())))
				.toList();
	}

}
