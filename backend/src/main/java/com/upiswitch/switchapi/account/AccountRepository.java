package com.upiswitch.switchapi.account;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

	Optional<Account> findByAccountNumber(String accountNumber);

	/**
	 * Row-locks the accounts for a transfer. Callers must order the account numbers in a
	 * consistent way (see TransferService) so concurrent transfers never lock rows in
	 * opposite order, which is what would cause deadlocks.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from Account a where a.accountNumber in :accountNumbers order by a.id")
	List<Account> findAllByAccountNumberInForUpdate(@Param("accountNumbers") List<String> accountNumbers);

}
