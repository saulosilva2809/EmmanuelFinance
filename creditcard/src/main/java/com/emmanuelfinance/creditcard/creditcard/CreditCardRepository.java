package com.emmanuelfinance.creditcard.creditcard;


import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CreditCardRepository extends JpaRepository<CreditCard, UUID>, JpaSpecificationExecutor<CreditCard> {
    Optional<CreditCard> findByIdAndUserIdAndDeletedFalse(UUID id, UUID userId);
    Optional<CreditCard> findByIdAndUserId(UUID id, UUID userId);
    List<CreditCard> findByAccountId(UUID accountId);
    List<CreditCard> findByAccountIdAndDeactivatedByAccountTrue(UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CreditCard> findForUpdateById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CreditCard> findForUpdateByIdAndUserId(UUID id, UUID userId);
}
