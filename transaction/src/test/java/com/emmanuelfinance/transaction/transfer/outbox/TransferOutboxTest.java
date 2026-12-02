package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import com.emmanuelfinance.transaction.outbox.OutboxEvent;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.outbox.OutboxService;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferMapper;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferEventOutboxEventType;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferOutboxEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("TransferOutbox")
class TransferOutboxTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxService outboxService = mock(OutboxService.class);
    private final TransferOutbox transferOutbox = new TransferOutbox(
            outboxService, new OutboxEventFactory(objectMapper), Mappers.getMapper(TransferMapper.class));

    private OutboxEvent registeredRow() {
        ArgumentCaptor<OutboxEvent> row = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxService).register(row.capture());
        return row.getValue();
    }

    @Test
    @DisplayName("Deve registrar a foto da transferência com o tipo e o id dela")
    void shouldRegisterTheSnapshotRow() {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();

        transferOutbox.transferChanged(transfer);
        OutboxEvent row = registeredRow();

        assertEquals(TransferOutboxEventType.TRANSFER_CHANGED.name(), row.getType().name());
        assertEquals(transfer.getId().toString(), row.getAggregateId());
    }

    @Test
    @DisplayName("Deve registrar o aviso do Kafka com o tipo e o id da transferência")
    void shouldRegisterTheEventRow() {
        UUID transferId = UUID.randomUUID();

        transferOutbox.transferCreatedEvent(new TransferCreatedEventDTO(
                transferId, UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN, UUID.randomUUID()));
        OutboxEvent row = registeredRow();

        assertEquals(TransferEventOutboxEventType.TRANSFER_CREATED.name(), row.getType().name());
        assertEquals(transferId.toString(), row.getAggregateId());
    }
}
