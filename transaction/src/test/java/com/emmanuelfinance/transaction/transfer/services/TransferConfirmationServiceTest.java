package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferConfirmedEvent;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferRepository;
import com.emmanuelfinance.transaction.transfer.TransferSelector;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferDomainException;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferErrorCode;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferConfirmationService")
class TransferConfirmationServiceTest {

    @Mock
    private TransferSelector transferSelector;

    @Mock
    private TransferRepository transferRepository;

    @Mock
    private TransferOutbox transferOutbox;

    @Mock
    private ProcessedEventService processedEventService;

    @InjectMocks
    private TransferConfirmationService transferConfirmationService;

    private final Transfer transfer = TransferTestDataBuilder.paidTransfer();
    private final TransferConfirmedEvent event = new TransferConfirmedEvent(transfer.getId(), UUID.randomUUID());

    private void stubTransfer(StatusTransactionEnum status) {
        transfer.setStatus(status);
        when(transferSelector.getTransferByIdForUpdate(transfer.getId())).thenReturn(transfer);
    }

    @Test
    @DisplayName("Deve marcar como paga uma transferência que estava processando, e registrar a foto no Outbox")
    void shouldMarkAProcessingTransferAsPaid() {
        stubTransfer(StatusTransactionEnum.PROCESSING);

        transferConfirmationService.confirm(event);

        assertEquals(StatusTransactionEnum.PAID, transfer.getStatus());
        // o saveAndFlush vem antes da foto, para o updatedAt já estar preenchido
        InOrder inOrder = inOrder(transferRepository, transferOutbox);
        inOrder.verify(transferRepository).saveAndFlush(transfer);
        inOrder.verify(transferOutbox).transferChanged(transfer);
    }

    @Test
    @DisplayName("Deve anotar o aviso como tratado na mesma operação")
    void shouldMarkTheEventAsProcessed() {
        stubTransfer(StatusTransactionEnum.PROCESSING);

        transferConfirmationService.confirm(event);

        verify(processedEventService).markAsProcessed(event.eventId());
    }

    @Test
    @DisplayName("Deve ignorar um aviso que já foi tratado, sem nem buscar a transferência")
    void shouldIgnoreARepeatedEvent() {
        when(processedEventService.alreadyProcessed(event.eventId())).thenReturn(true);

        transferConfirmationService.confirm(event);

        verify(processedEventService, never()).markAsProcessed(event.eventId());
        verifyNoInteractions(transferSelector, transferRepository, transferOutbox);
    }

    @Test
    @DisplayName("Não deve mudar uma transferência que já falhou antes de a confirmação chegar")
    void shouldNotChangeATransferThatAlreadyFailed() {
        stubTransfer(StatusTransactionEnum.FAILED);

        transferConfirmationService.confirm(event);

        assertEquals(StatusTransactionEnum.FAILED, transfer.getStatus());
        verifyNoInteractions(transferRepository, transferOutbox);
    }

    @Test
    @DisplayName("Não deve gravar de novo uma transferência que já está paga")
    void shouldNotSaveATransferThatIsAlreadyPaid() {
        stubTransfer(StatusTransactionEnum.PAID);

        transferConfirmationService.confirm(event);

        verifyNoInteractions(transferRepository, transferOutbox);
    }

    @Test
    @DisplayName("Deve deixar o erro subir quando a transferência não existir, para o Kafka tratar a mensagem")
    void shouldPropagateWhenTheTransferDoesNotExist() {
        when(transferSelector.getTransferByIdForUpdate(event.transferId()))
                .thenThrow(new TransferDomainException(TransferErrorCode.TRANSFER_NOT_FOUND));

        assertThrows(TransferDomainException.class, () -> transferConfirmationService.confirm(event));

        verifyNoInteractions(transferRepository, transferOutbox);
    }
}
