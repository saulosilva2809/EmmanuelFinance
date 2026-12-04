package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.exceptions.TransactionNotFound;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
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
@DisplayName("TransactionConfirmationService")
class TransactionConfirmationServiceTest {

    @Mock
    private TransactionSelector transactionSelector;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private TransactionOutbox transactionOutbox;

    @Mock
    private ProcessedEventService processedEventService;

    @InjectMocks
    private TransactionConfirmationService transactionConfirmationService;

    private final Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
    private final TransactionConfirmedEvent event = new TransactionConfirmedEvent(transaction.getId(), UUID.randomUUID());

    private void stubTransaction(StatusTransactionEnum status) {
        transaction.setStatus(status);
        when(transactionSelector.getTransactionByIdForUpdate(transaction.getId())).thenReturn(transaction);
    }

    @Test
    @DisplayName("Deve marcar como paga uma transação que estava processando, e registrar a foto no Outbox")
    void shouldMarkAProcessingTransactionAsPaid() {
        stubTransaction(StatusTransactionEnum.PROCESSING);

        transactionConfirmationService.confirm(event);

        assertEquals(StatusTransactionEnum.PAID, transaction.getStatus());
        // o saveAndFlush vem antes da foto, para o updatedAt já estar preenchido
        InOrder inOrder = inOrder(transactionRepository, transactionOutbox);
        inOrder.verify(transactionRepository).saveAndFlush(transaction);
        inOrder.verify(transactionOutbox).transactionChanged(transaction);
    }

    @Test
    @DisplayName("Deve anotar o aviso como tratado na mesma operação")
    void shouldMarkTheEventAsProcessed() {
        stubTransaction(StatusTransactionEnum.PROCESSING);

        transactionConfirmationService.confirm(event);

        verify(processedEventService).markAsProcessed(event.eventId());
    }

    @Test
    @DisplayName("Deve ignorar um aviso que já foi tratado, sem nem buscar a transação")
    void shouldIgnoreARepeatedEvent() {
        when(processedEventService.alreadyProcessed(event.eventId())).thenReturn(true);

        transactionConfirmationService.confirm(event);

        verify(processedEventService, never()).markAsProcessed(event.eventId());
        verifyNoInteractions(transactionSelector, transactionRepository, transactionOutbox);
    }

    @Test
    @DisplayName("Não deve mudar uma transação que já falhou antes de a confirmação chegar")
    void shouldNotChangeATransactionThatAlreadyFailed() {
        stubTransaction(StatusTransactionEnum.FAILED);

        transactionConfirmationService.confirm(event);

        assertEquals(StatusTransactionEnum.FAILED, transaction.getStatus());
        verifyNoInteractions(transactionRepository, transactionOutbox);
    }

    @Test
    @DisplayName("Não deve gravar de novo uma transação que já está paga")
    void shouldNotSaveATransactionThatIsAlreadyPaid() {
        stubTransaction(StatusTransactionEnum.PAID);

        transactionConfirmationService.confirm(event);

        verifyNoInteractions(transactionRepository, transactionOutbox);
    }

    @Test
    @DisplayName("Deve deixar o erro subir quando a transação não existir, para o Kafka tratar a mensagem")
    void shouldPropagateWhenTheTransactionDoesNotExist() {
        when(transactionSelector.getTransactionByIdForUpdate(event.transactionId())).thenThrow(new TransactionNotFound());

        assertThrows(TransactionNotFound.class, () -> transactionConfirmationService.confirm(event));

        verifyNoInteractions(transactionRepository, transactionOutbox);
    }
}
