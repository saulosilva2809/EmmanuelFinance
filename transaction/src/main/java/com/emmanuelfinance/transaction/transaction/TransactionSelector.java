package com.emmanuelfinance.transaction.transaction;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.shared.modules.transaction.transaction.exceptions.TransactionNotFound;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class TransactionSelector {

    private final TransactionRepository transactionRepository;
    private final SecurityUtils securityUtils;

    public Transaction getTransactionById(UUID id) {
        UUID userId = securityUtils.getCurrentUserId();
        Transaction transaction = transactionRepository.findByIdAndUserIdAndDeletedFalse(
                id,
                userId
        ).orElseThrow(() -> new TransactionNotFound());

        return transaction;
    }

    public Transaction getTransactionByIdForUpdate(UUID transactionId) {
        return transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(TransactionNotFound::new);
    }

    public Transaction getTransactionByIdAndUserIncludingDeletedForUpdate(UUID transactionId) {
        UUID userId = securityUtils.getCurrentUserId();
        return transactionRepository.findByIdAndUserIdForUpdateIncludingDeleted(transactionId, userId)
                .orElseThrow(TransactionNotFound::new);
    }

    public Transaction getTransactionByUserIdAndIdForUpdate(UUID transactionId) {
        UUID userId = securityUtils.getCurrentUserId();
        return transactionRepository.findByIdAndUserIdForUpdate(transactionId, userId)
                .orElseThrow(TransactionNotFound::new);
    }

    public List<Transaction> getPendingTransactionsAfter(LocalDateTime date) {
        return transactionRepository.findByStatusAndDateAfter(
                StatusTransactionEnum.PENDING,
                date
        );
    }

    public List<Transaction> getPendingTransactionsBefore(LocalDateTime date) {
        return transactionRepository.findByStatusAndDateBefore(
                StatusTransactionEnum.PENDING,
                date
        );
    }

    public List<Transaction> getByScheduledTrueAndAccountId(UUID accountId) {
        return transactionRepository.findPendingScheduledByAccountIdForUpdate(accountId);
    }
}
