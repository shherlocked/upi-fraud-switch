package com.upiswitch.switchapi.fraud;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudFlagRepository extends JpaRepository<FraudFlag, UUID> {

	List<FraudFlag> findAllByOrderByCreatedAtDescIdDesc(Limit limit);

	List<FraudFlag> findBySeverityOrderByCreatedAtDescIdDesc(Severity severity, Limit limit);

	List<FraudFlag> findByTransactionIdOrderByCreatedAtDescIdDesc(UUID transactionId);

}
