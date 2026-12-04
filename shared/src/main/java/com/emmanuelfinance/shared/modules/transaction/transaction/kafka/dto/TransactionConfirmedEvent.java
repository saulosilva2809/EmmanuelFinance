package com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto;

import java.util.UUID;

public record TransactionConfirmedEvent(
        UUID transactionId,
        UUID eventId
) {}
