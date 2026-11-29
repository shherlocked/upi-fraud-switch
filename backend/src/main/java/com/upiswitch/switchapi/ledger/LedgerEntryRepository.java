package com.upiswitch.switchapi.ledger;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

	List<LedgerEntry> findByAccountId(UUID accountId);

	List<LedgerEntry> findByTransactionId(UUID transactionId);

}
