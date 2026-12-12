package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.transaction.outbox.OutboxEvent;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.outbox.OutboxService;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferMapper;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferEventOutboxEventType;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferOutboxEventType;
import com.emmanuelfinance.transaction.transfer.query.TransferDocument;
import com.emmanuelfinance.transaction.transfer.query.TransferProjector;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("TransferOutboxDispatcher")
class TransferOutboxDispatcherTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxService outboxService = mock(OutboxService.class);
    private final TransferOutbox transferOutbox = new TransferOutbox(
            outboxService, new OutboxEventFactory(objectMapper), Mappers.getMapper(TransferMapper.class),
            new TransferOutboxUtils());
    private final TransferProjector projector = mock(TransferProjector.class);
    private final TransferOutboxDispatcher dispatcher = new TransferOutboxDispatcher(objectMapper, projector);

    private OutboxEvent registeredRow() {
        ArgumentCaptor<OutboxEvent> row = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxService).register(row.capture());
        return row.getValue();
    }

    @Test
    @DisplayName("Deve aceitar só o tipo da foto da transferência")
    void shouldSupportOnlyTheTransferChangedType() {
        assertTrue(dispatcher.supports(TransferOutboxEventType.TRANSFER_CHANGED));
        assertFalse(dispatcher.supports(TransferEventOutboxEventType.TRANSFER_CREATED));
    }

    @Test
    @DisplayName("Deve entregar a foto da transferência ao Mongo, com a marca de excluída")
    void shouldDeliverTheSnapshotToMongo() throws Exception {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        transfer.setDeleted(true);
        transferOutbox.transferChanged(transfer);
        OutboxEvent row = registeredRow();

        // o tipo volta do banco como texto, e o dispatcher precisa reconhecê-lo assim mesmo
        assertTrue(dispatcher.supports(row.getType()));
        dispatcher.dispatch(row);

        ArgumentCaptor<TransferDocument> snapshot = ArgumentCaptor.forClass(TransferDocument.class);
        verify(projector).project(snapshot.capture());
        assertEquals(transfer.getId(), snapshot.getValue().getId());
        assertEquals(transfer.getAmount(), snapshot.getValue().getAmount());
        assertEquals(transfer.getStatus(), snapshot.getValue().getStatus());
        assertTrue(snapshot.getValue().isDeleted());
    }
}
