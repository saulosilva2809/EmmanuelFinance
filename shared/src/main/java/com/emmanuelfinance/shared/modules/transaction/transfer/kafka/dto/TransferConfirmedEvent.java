package com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto;

import java.util.UUID;

public record TransferConfirmedEvent(UUID transferId, UUID eventId) {
}
