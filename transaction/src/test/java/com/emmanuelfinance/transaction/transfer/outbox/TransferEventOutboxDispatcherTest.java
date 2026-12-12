package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferDeletedAndRestoreEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferUpdatedEventDTO;
import com.emmanuelfinance.transaction.outbox.OutboxEvent;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.transfer.kafka.TransferProducer;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferEventOutboxEventType;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferOutboxEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@DisplayName("TransferEventOutboxDispatcher")
class TransferEventOutboxDispatcherTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxEventFactory outboxEventFactory = new OutboxEventFactory(objectMapper);
    private final TransferProducer producer = mock(TransferProducer.class);
    private final TransferEventOutboxDispatcher dispatcher = new TransferEventOutboxDispatcher(objectMapper, producer);

    @Test
    @DisplayName("Deve aceitar só os tipos de aviso do Kafka")
    void shouldSupportOnlyTheEventTypes() {
        assertTrue(dispatcher.supports(TransferEventOutboxEventType.TRANSFER_CREATED));
        assertFalse(dispatcher.supports(TransferOutboxEventType.TRANSFER_CHANGED));
    }

    @Test
    @DisplayName("Deve mandar cada aviso (criada, atualizada, excluída, restaurada) para o seu método do producer")
    void shouldSendEachEventToItsProducerMethod() throws Exception {
        UUID id = UUID.randomUUID();
        TransferCreatedEventDTO created = new TransferCreatedEventDTO(
                id, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.55"), UUID.randomUUID());
        TransferUpdatedEventDTO updated = new TransferUpdatedEventDTO(id, UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("1.25"), UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.55"), UUID.randomUUID());
        TransferDeletedAndRestoreEventDTO event = new TransferDeletedAndRestoreEventDTO(
                id, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("10.55"), UUID.randomUUID());

        List<OutboxEvent> rows = List.of(
                outboxEventFactory.create(TransferEventOutboxEventType.TRANSFER_CREATED, id, created),
                outboxEventFactory.create(TransferEventOutboxEventType.TRANSFER_UPDATED, id, updated),
                outboxEventFactory.create(TransferEventOutboxEventType.TRANSFER_DELETED, id, event),
                outboxEventFactory.create(TransferEventOutboxEventType.TRANSFER_RESTORED, id, event)
        );
        for (OutboxEvent row : rows) {
            dispatcher.dispatch(row);
        }

        verify(producer).publishTransferCreated(created);
        verify(producer).publishTransferUpdated(updated);
        verify(producer).publishTransferDeleted(event);
        verify(producer).publishTransferRestore(event);
    }
}
