package com.emmanuelfinance.transaction.transfer;

import com.emmanuelfinance.shared.enums.FailedOperationEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferFailedEvent;
import com.emmanuelfinance.transaction.transfer.kafka.TransferListener;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
import com.emmanuelfinance.transaction.transfer.services.TransferEventsService;
import com.emmanuelfinance.transaction.transfer.services.TransferFailureService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Avisos da transferência e compensação de falhas")
class TransferEventsAndFailureTest {

    @Mock
    private TransferRepository transferRepository;

    @Mock
    private TransferOutbox transferOutbox;

    @InjectMocks
    private TransferEventsService transferEventsService;

    private final Transfer transfer = TransferTestData.paidTransfer();

    private void compensate(TransferFailedEvent event) {
        when(transferRepository.findById(transfer.getId())).thenReturn(Optional.of(transfer));

        new TransferFailureService(transferRepository, transferOutbox).compensate(event);
    }

    private TransferFailedEvent failed(FailedOperationEnum operation) {
        return new TransferFailedEvent(transfer.getId(), operation, null, null, null);
    }

    @Nested
    @DisplayName("TransferEventsService")
    class Events {

        @Test
        @DisplayName("registra no outbox os avisos de criação, exclusão e restauração de uma transferência paga")
        void shouldRegisterTheEventsOfAPaidTransfer() {
            transferEventsService.publishCreatedIfPaid(transfer);
            transferEventsService.publishDeletedIfPaid(transfer);
            transferEventsService.publishRestoredIfPaid(transfer);

            verify(transferOutbox).transferCreatedEvent(argThat(event -> transfer.getId().equals(event.transferId())
                    && event.eventId() != null));
            verify(transferOutbox).transferDeletedEvent(any());
            verify(transferOutbox).transferRestoredEvent(any());
        }

        @Test
        @DisplayName("não avisa a conta sobre uma transferência que falhou")
        void shouldNotWarnTheAccountAboutAFailedTransfer() {
            transfer.setStatus(StatusTransactionEnum.FAILED);

            transferEventsService.publishCreatedIfPaid(transfer);
            transferEventsService.publishDeletedIfPaid(transfer);

            verifyNoInteractions(transferOutbox);
        }

        @Test
        @DisplayName("não avisa uma atualização que deixou o valor igual")
        void shouldNotWarnAboutAnUpdateThatKeepsTheAmount() {
            transferEventsService.publishUpdatedIfPaid(transfer, transfer.getSourceAccountId(),
                    transfer.getDestinationAccountId(), new BigDecimal("100"));

            verifyNoInteractions(transferOutbox);
        }

        @Test
        @DisplayName("avisa uma atualização que muda o saldo, levando o valor antigo")
        void shouldWarnAboutAnUpdateThatChangesTheBalance() {
            transferEventsService.publishUpdatedIfPaid(transfer, transfer.getSourceAccountId(),
                    transfer.getDestinationAccountId(), BigDecimal.ONE);

            verify(transferOutbox).transferUpdatedEvent(argThat(event -> BigDecimal.ONE.equals(event.oldAmount())));
        }
    }

    @Nested
    @DisplayName("TransferFailureService (compensação)")
    class Failure {

        @Test
        @DisplayName("marca como falha uma criação que não pôde ser aplicada")
        void shouldMarkAFailedCreation() {
            compensate(failed(FailedOperationEnum.CREATE));

            assertEquals(StatusTransactionEnum.FAILED, transfer.getStatus());
            verify(transferRepository).saveAndFlush(transfer);
            verify(transferOutbox).transferChanged(transfer);
        }

        @Test
        @DisplayName("volta contas e valor antigos depois de uma atualização que falhou")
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
        @DisplayName("desfaz uma exclusão que falhou, voltando a transferência a ativa")
        void shouldUndoAFailedDeletion() {
            transfer.setDeleted(true);

            compensate(failed(FailedOperationEnum.DELETE));

            assertFalse(transfer.isDeleted());
        }

        @Test
        @DisplayName("desfaz uma restauração que falhou, voltando a transferência a excluída")
        void shouldUndoAFailedRestore() {
            compensate(failed(FailedOperationEnum.RESTORE));

            assertTrue(transfer.isDeleted());
            verify(transferOutbox).transferDeleted(transfer);
        }

        @Test
        @DisplayName("o listener só repassa o evento de falha para o service")
        void shouldDelegateTheFailureFromTheListener() {
            TransferFailureService service = mock(TransferFailureService.class);
            TransferFailedEvent event = failed(FailedOperationEnum.CREATE);

            new TransferListener(service).handleTransferFailed(event);

            verify(service).compensate(event);
        }
    }
}
