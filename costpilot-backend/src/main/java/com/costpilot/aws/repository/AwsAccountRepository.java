package com.costpilot.aws.repository;

import com.costpilot.aws.entity.AwsAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface AwsAccountRepository extends JpaRepository<AwsAccount, UUID> {

    Optional<AwsAccount> findByAccountId(String accountId);

    boolean existsByAccountId(String accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT account FROM AwsAccount account WHERE account.id = :accountId")
    Optional<AwsAccount> findByIdForUpdate(@Param("accountId") UUID accountId);
}
