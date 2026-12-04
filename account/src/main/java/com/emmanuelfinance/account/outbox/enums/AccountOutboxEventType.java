package com.emmanuelfinance.account.outbox.enums;

import com.emmanuelfinance.shared.outbox.enums.OutboxEventType;

public enum AccountOutboxEventType implements OutboxEventType {

    ACCOUNT_CREATED,
    ACCOUNT_DELETED,
    ACCOUNT_RESTORED,
    ACCOUNT_CHANGED,
    TRANSACTION_CONFIRMED,
    TRANSFER_CONFIRMED
}
