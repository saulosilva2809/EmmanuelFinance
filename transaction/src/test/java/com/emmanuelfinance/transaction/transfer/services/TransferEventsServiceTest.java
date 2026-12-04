package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferEventsService")
class TransferEventsServiceTest {

    @Mock
    private TransferOutbox transferOutbox;

    @InjectMocks
    private TransferEventsService transferEventsService;

    private final Transfer transfer = TransferTestDataBuilder.paidTransfer();

    @Test
    @DisplayName("Deve registrar no outbox o aviso de criação de uma transferência processando")
    void shouldRegisterTheCreationOfAProcessingTransfer() {
        transfer.setStatus(StatusTransactionEnum.PROCESSING);

        transferEventsService.publishCreatedIfProcessing(transfer);

        verify(transferOutbox).transferCreatedEvent(argThat(event -> transfer.getId().equals(event.transferId())
                && event.eventId() != null));
    }

    @Test
    @DisplayName("Não deve avisar a criação de uma transferência que já está paga")
    void shouldNotRegisterTheCreationOfAPaidTransfer() {
        transferEventsService.publishCreatedIfProcessing(transfer);

        verifyNoInteractions(transferOutbox);
    }

    @Test
    @DisplayName("Deve registrar no outbox os avisos de exclusão e restauração de uma transferência paga")
    void shouldRegisterTheEventsOfAPaidTransfer() {
        transferEventsService.publishDeletedIfPaid(transfer);
        transferEventsService.publishRestoredIfPaid(transfer);

        verify(transferOutbox).transferDeletedEvent(any());
        verify(transferOutbox).transferRestoredEvent(any());
    }

    @Test
    @DisplayName("Não deve avisar a conta sobre uma transferência que falhou")
    void shouldNotWarnTheAccountAboutAFailedTransfer() {
        transfer.setStatus(StatusTransactionEnum.FAILED);

        transferEventsService.publishCreatedIfProcessing(transfer);
        transferEventsService.publishDeletedIfPaid(transfer);

        verifyNoInteractions(transferOutbox);
    }

    @Test
    @DisplayName("Não deve avisar uma atualização que deixou o valor igual")
    void shouldNotWarnAboutAnUpdateThatKeepsTheAmount() {
        transferEventsService.publishUpdatedIfPaid(transfer, transfer.getSourceAccountId(),
                transfer.getDestinationAccountId(), new BigDecimal("100"));

        verifyNoInteractions(transferOutbox);
    }

    @Test
    @DisplayName("Deve avisar uma atualização que muda o saldo, levando o valor antigo")
    void shouldWarnAboutAnUpdateThatChangesTheBalance() {
        transferEventsService.publishUpdatedIfPaid(transfer, transfer.getSourceAccountId(),
                transfer.getDestinationAccountId(), BigDecimal.ONE);

        verify(transferOutbox).transferUpdatedEvent(argThat(event -> BigDecimal.ONE.equals(event.oldAmount())));
    }
}
