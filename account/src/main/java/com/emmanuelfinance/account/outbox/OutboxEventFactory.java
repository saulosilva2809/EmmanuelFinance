package com.emmanuelfinance.account.outbox;

import com.emmanuelfinance.account.Account;
import com.emmanuelfinance.account.AccountMapper;
import com.emmanuelfinance.account.outbox.enums.AccountOutboxEventType;
import com.emmanuelfinance.account.query.AccountDocument;
import com.emmanuelfinance.shared.modules.account.dto.AccountEventDTO;
import com.emmanuelfinance.shared.modules.account.enums.StatusEventEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferConfirmedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class OutboxEventFactory {

    private final ObjectMapper objectMapper;
    private final AccountMapper accountMapper;

    public OutboxEvent accountCreatedEvent(Account account) {
        return accountEvent(AccountOutboxEventType.ACCOUNT_CREATED, account, StatusEventEnum.CREATED);
    }

    public OutboxEvent accountDeletedEvent(Account account) {
        return accountEvent(AccountOutboxEventType.ACCOUNT_DELETED, account, StatusEventEnum.DELETED);
    }

    public OutboxEvent accountRestoredEvent(Account account) {
        return accountEvent(AccountOutboxEventType.ACCOUNT_RESTORED, account, StatusEventEnum.RESTORE);
    }

    public OutboxEvent accountSnapshot(Account account, boolean deleted) {
        AccountDocument snapshot = accountMapper.toDocument(account);
        snapshot.setDeleted(deleted);

        return create(AccountOutboxEventType.ACCOUNT_CHANGED, account.getId(), snapshot);
    }

    public OutboxEvent transactionConfirmedEvent(UUID transactionId) {
        TransactionConfirmedEvent event = new TransactionConfirmedEvent(transactionId, UUID.randomUUID());
        return create(AccountOutboxEventType.TRANSACTION_CONFIRMED, transactionId, event);
    }

    public OutboxEvent transferConfirmedEvent(UUID transferId) {
        TransferConfirmedEvent event = new TransferConfirmedEvent(transferId, UUID.randomUUID());
        return create(AccountOutboxEventType.TRANSFER_CONFIRMED, transferId, event);
    }

    private OutboxEvent accountEvent(AccountOutboxEventType type, Account account, StatusEventEnum status) {
        return create(type, account.getId(), new AccountEventDTO(account.getId(), account.getUserId(), status));
    }

    private OutboxEvent create(AccountOutboxEventType type, UUID aggregateId, Object payload) {
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setType(type);
        outboxEvent.setAggregateId(aggregateId.toString());
        outboxEvent.setPayload(objectMapper.valueToTree(payload));
        outboxEvent.setCreatedAt(LocalDateTime.now());

        return outboxEvent;
    }
}
