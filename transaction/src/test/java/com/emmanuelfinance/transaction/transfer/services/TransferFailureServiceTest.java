package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.shared.enums.FailedOperationEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferFailedEvent;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferRepository;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferFailureService")
class TransferFailureServiceTest {

    @Mock
    private TransferRepository transferRepository;

    @Mock
    private TransferOutbox transferOutbox;

    @InjectMocks
    private TransferFailureService transferFailureService;

    private final Transfer transfer = TransferTestDataBuilder.paidTransfer();

    private void compensate(TransferFailedEvent event) {
        when(transferRepository.findById(transfer.getId())).thenReturn(Optional.of(transfer));

        transferFailureService.compensate(event);
    }

    private TransferFailedEvent failed(FailedOperationEnum operation) {
        return new TransferFailedEvent(transfer.getId(), operation, null, null, null);
    }

    @Test
    @DisplayName("Deve marcar como falha uma criação que não pôde ser aplicada")
    void shouldMarkAFailedCreation() {
        compensate(failed(FailedOperationEnum.CREATE));

        assertEquals(StatusTransactionEnum.FAILED, transfer.getStatus());
        verify(transferRepository).saveAndFlush(transfer);
        verify(transferOutbox).transferChanged(transfer);
    }

    @Test
    @DisplayName("Deve voltar contas e valor antigos depois de uma atualização que falhou")
    void shouldGoBackToTheOldValuesAfterAFailedUpdate() {
        UUID source = UUID.randomUUID();
        UUID destination = UUID.randomUUID();

        compensate(new TransferFailedEvent(
                transfer.getId(), FailedOperationEnum.UPDATE, source, destination, BigDecimal.ONE));

        assertEquals(source, transfer.getSourceAccountId());
        assertEquals(destination, transfer.getDestinationAccountId());
        assertEquals(BigDecimal.ONE, transfer.getAmount());
    }

    @Test
    @DisplayName("Deve desfazer uma exclusão que falhou, voltando a transferência a ativa")
    void shouldUndoAFailedDeletion() {
        transfer.setDeleted(true);

        compensate(failed(FailedOperationEnum.DELETE));

        assertFalse(transfer.isDeleted());
    }

    @Test
    @DisplayName("Deve desfazer uma restauração que falhou, voltando a transferência a excluída")
    void shouldUndoAFailedRestore() {
        compensate(failed(FailedOperationEnum.RESTORE));

        assertTrue(transfer.isDeleted());
        verify(transferOutbox).transferChanged(transfer);
        verify(transferOutbox, never()).transferDeleted(any());
    }
}
