package com.upiswitch.switchapi.transaction;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

	Optional<Transaction> findByIdempotencyKey(String idempotencyKey);

	List<Transaction> findTop50ByOrderByCreatedAtDescIdDesc();

	/**
	 * Completed transfers sent by one account within [from, to] inclusive, backing the
	 * RAPID_REPEAT fraud rule.
	 */
	@Query("select count(t) from Transaction t where t.fromAccountId = :fromAccountId"
			+ " and t.status = com.upiswitch.switchapi.transaction.Transaction.Status.COMPLETED"
			+ " and t.createdAt >= :from and t.createdAt <= :to")
	long countCompletedBySenderSince(@Param("fromAccountId") UUID fromAccountId,
			@Param("from") OffsetDateTime from, @Param("to") OffsetDateTime to);

	/**
	 * True if the sender already completed a different transfer to this receiver, backing the
	 * NEW_PAYEE_LARGE_AMOUNT fraud rule.
	 */
	boolean existsByFromAccountIdAndToAccountIdAndStatusAndIdNot(UUID fromAccountId, UUID toAccountId,
			Transaction.Status status, UUID id);

	List<Transaction> findAllByIdIn(Collection<UUID> ids);

}
