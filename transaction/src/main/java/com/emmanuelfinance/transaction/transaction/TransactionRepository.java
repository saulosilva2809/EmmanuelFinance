package com.emmanuelfinance.transaction.transaction;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {
    boolean existsByIdempotencyKey(String idempotencyKey);
    boolean existsByCategoryIdAndUserId(UUID categoryId, UUID userId);

    Optional<Transaction> findByIdAndUserIdAndDeletedFalse(UUID id, UUID userId);

    List<Transaction> findByStatusAndDateAfter(
            StatusTransactionEnum status,
            LocalDateTime date
    );

    List<Transaction> findByStatusAndDateBefore(
            StatusTransactionEnum status,
            LocalDateTime date
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.accountId = :accountId and t.scheduled = true " +
            "and t.status = 'PENDING' and t.deleted = false")
    List<Transaction> findPendingScheduledByAccountIdForUpdate(@Param("accountId") UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id")
    Optional<Transaction> findByIdForUpdate(@Param("id") UUID transactionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id and t.userId = :userId")
    Optional<Transaction> findByIdAndUserIdForUpdateIncludingDeleted(@Param("id") UUID transactionId, @Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id and t.userId = :userId and t.deleted = false")
    Optional<Transaction> findByIdAndUserIdForUpdate(@Param("id") UUID transactionId, @Param("userId") UUID userId);
}
