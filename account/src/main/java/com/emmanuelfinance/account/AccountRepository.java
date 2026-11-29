package com.emmanuelfinance.account;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {
    Optional<Account> findByIdAndUserIdAndDeletedFalse(UUID id, UUID userId);

    Optional<Account> findIncludingDeletedByIdAndUserId(UUID id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Account> findForUpdateById(UUID id);

    boolean existsByIdAndUserIdAndDeletedFalse(UUID id, UUID userId);
}