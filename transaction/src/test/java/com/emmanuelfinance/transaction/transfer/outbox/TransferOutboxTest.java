package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferUpdatedEventDTO;
import com.emmanuelfinance.transaction.outbox.OutboxEvent;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.outbox.OutboxService;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferMapper;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferEventOutboxEventType;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferOutboxEventType;
import com.emmanuelfinance.transaction.transfer.query.TransferDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("Deve registrar a foto e os avisos da transferência no outbox")
class TransferOutboxTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxService outboxService = mock(OutboxService.class);
    private final TransferOutbox transferOutbox = new TransferOutbox(
            outboxService, new OutboxEventFactory(objectMapper), Mappers.getMapper(TransferMapper.class),
            new TransferOutboxUtils());

    private List<OutboxEvent> registeredRows(int expected) {
        ArgumentCaptor<OutboxEvent> rows = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxService, times(expected)).register(rows.capture());
        return rows.getAllValues();
    }

    private TransferDocument snapshot(OutboxEvent row) throws Exception {
        assertEquals(TransferOutboxEventType.TRANSFER_CHANGED.name(), row.getType().name());
        return objectMapper.treeToValue(row.getPayload(), TransferDocument.class);
    }

    @Test
    @DisplayName("Deve gravar a foto e o aviso de criação de uma transferência processando")
    void shouldRegisterTheCreationOfAProcessingTransfer() throws Exception {
        Transfer transfer = TransferTestDataBuilder.processingTransfer();

        transferOutbox.transferCreated(transfer);
        List<OutboxEvent> rows = registeredRows(2);

        assertEquals(transfer.getId().toString(), rows.get(0).getAggregateId());
        assertFalse(snapshot(rows.get(0)).isDeleted());
        assertEquals(TransferEventOutboxEventType.TRANSFER_CREATED.name(), rows.get(1).getType().name());
        assertEquals(transfer.getId().toString(), rows.get(1).getAggregateId());
        TransferCreatedEventDTO event = objectMapper.treeToValue(rows.get(1).getPayload(), TransferCreatedEventDTO.class);
        assertEquals(transfer.getId(), event.transferId());
        assertNotNull(event.eventId());
    }

    @Test
    @DisplayName("Não deve avisar a criação de uma transferência que já está paga")
    void shouldNotWarnTheCreationOfAPaidTransfer() throws Exception {
        transferOutbox.transferCreated(TransferTestDataBuilder.paidTransfer());

        snapshot(registeredRows(1).get(0));
    }

    @Test
    @DisplayName("Deve avisar uma atualização que muda o saldo, levando os valores antigos")
    void shouldWarnAboutAnUpdateThatChangesTheBalance() throws Exception {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        UUID oldSource = UUID.randomUUID();

        transferOutbox.transferUpdated(transfer, oldSource, transfer.getDestinationAccountId(), BigDecimal.ONE);
        List<OutboxEvent> rows = registeredRows(2);

        snapshot(rows.get(0));
        assertEquals(TransferEventOutboxEventType.TRANSFER_UPDATED.name(), rows.get(1).getType().name());
        TransferUpdatedEventDTO event = objectMapper.treeToValue(rows.get(1).getPayload(), TransferUpdatedEventDTO.class);
        assertEquals(oldSource, event.oldSourceAccountId());
        assertEquals(0, BigDecimal.ONE.compareTo(event.oldAmount()));
        assertNotNull(event.eventId());
    }

    @Test
    @DisplayName("Não deve avisar uma atualização que deixou o saldo igual")
    void shouldNotWarnAboutAnUpdateThatKeepsTheBalance() throws Exception {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();

        transferOutbox.transferUpdated(transfer, transfer.getSourceAccountId(),
                transfer.getDestinationAccountId(), new BigDecimal("100"));

        snapshot(registeredRows(1).get(0));
    }

    @Test
    @DisplayName("Não deve avisar a atualização de uma transferência que não está paga")
    void shouldNotWarnAboutAnUpdateOfAnUnpaidTransfer() throws Exception {
        Transfer transfer = TransferTestDataBuilder.processingTransfer();

        transferOutbox.transferUpdated(transfer, UUID.randomUUID(), UUID.randomUUID(), BigDecimal.ONE);

        snapshot(registeredRows(1).get(0));
    }

    @Test
    @DisplayName("Deve marcar a foto como excluída e avisar a exclusão de uma transferência paga")
    void shouldMarkTheSnapshotAndWarnTheDeletion() throws Exception {
        transferOutbox.transferDeleted(TransferTestDataBuilder.paidTransfer());
        List<OutboxEvent> rows = registeredRows(2);

        assertTrue(snapshot(rows.get(0)).isDeleted());
        assertEquals(TransferEventOutboxEventType.TRANSFER_DELETED.name(), rows.get(1).getType().name());
    }

    @Test
    @DisplayName("Deve tirar a marca de excluída e avisar a restauração no tipo dela")
    void shouldUnmarkTheSnapshotAndWarnTheRestore() throws Exception {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        transfer.setDeleted(true);

        transferOutbox.transferRestored(transfer);
        List<OutboxEvent> rows = registeredRows(2);

        assertFalse(snapshot(rows.get(0)).isDeleted());
        assertEquals(TransferEventOutboxEventType.TRANSFER_RESTORED.name(), rows.get(1).getType().name());
    }

    @Test
    @DisplayName("Não deve avisar a exclusão nem a restauração de uma transferência que falhou")
    void shouldNotWarnTheAccountAboutAFailedTransfer() throws Exception {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        transfer.setStatus(StatusTransactionEnum.FAILED);

        transferOutbox.transferDeleted(transfer);
        transferOutbox.transferRestored(transfer);

        for (OutboxEvent row : registeredRows(2)) {
            snapshot(row);
        }
    }

    @Test
    @DisplayName("Deve gravar só a foto na confirmação e na compensação, com a marca de excluída da transferência")
    void shouldRegisterOnlyTheSnapshotWhenChanged() throws Exception {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        transfer.setDeleted(true);

        transferOutbox.transferChanged(transfer);

        assertTrue(snapshot(registeredRows(1).get(0)).isDeleted());
    }
}
