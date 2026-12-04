package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionUpdatedEvent;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import com.emmanuelfinance.transaction.transaction.services.TransactionOutboxEventsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TransactionOutboxEventsServiceTest {

    @Mock
    private TransactionOutbox transactionOutbox;

    @InjectMocks
    private TransactionOutboxEventsService transactionOutboxEventsService;

    private Transaction transaction(StatusTransactionEnum status, LocalDateTime date) {
        Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
        transaction.setStatus(status);
        transaction.setDate(date);
        return transaction;
    }

    @Nested
    @DisplayName("Cenários do publishTransactionCreatedEventIfProcessing")
    class CreatedTests {

        @Test
        @DisplayName("Deve publicar o evento com os dados da transação quando estiver PROCESSING")
        void shouldPublishWhenProcessing() {
            LocalDateTime date = LocalDateTime.of(2026, 10, 5, 10, 0);
            Transaction transaction = transaction(StatusTransactionEnum.PROCESSING, date);

            transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(transaction);

            ArgumentCaptor<TransactionCreatedEvent> captor = ArgumentCaptor.forClass(TransactionCreatedEvent.class);
            verify(transactionOutbox, times(1)).transactionCreatedEvent(captor.capture());
            TransactionCreatedEvent event = captor.getValue();

            assertEquals(transaction.getId(), event.transactionId());
            assertEquals(transaction.getAccountId(), event.accountId());
            assertEquals(transaction.getCreditCardId(), event.creditCardId());
            assertEquals(transaction.getUserId(), event.userId());
            assertEquals(transaction.getAmount(), event.amount());
            assertEquals(transaction.getInstallmentsCount(), event.installmentsCount());
            assertEquals(TypeTransactionEnum.EXPENSE, event.type());
            assertEquals(StatusTransactionEnum.PROCESSING, event.status());
            assertEquals(date, event.date());
        }

        @Test
        @DisplayName("Deve usar a data atual quando a transação não tiver data")
        void shouldUseNowWhenDateIsNull() {
            Transaction transaction = transaction(StatusTransactionEnum.PROCESSING, null);
            LocalDateTime before = LocalDateTime.now();

            transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(transaction);

            ArgumentCaptor<TransactionCreatedEvent> captor = ArgumentCaptor.forClass(TransactionCreatedEvent.class);
            verify(transactionOutbox).transactionCreatedEvent(captor.capture());
            assertNotNull(captor.getValue().date());
            assertFalse(captor.getValue().date().isBefore(before));
        }

        @Test
        @DisplayName("Não deve publicar quando a transação estiver PENDING, PAID ou FAILED")
        void shouldNotPublishWhenNotProcessing() {
            transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(transaction(StatusTransactionEnum.PENDING, null));
            transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(transaction(StatusTransactionEnum.FAILED, null));
            transactionOutboxEventsService.publishTransactionCreatedEventIfProcessing(transaction(StatusTransactionEnum.PAID, null));

            verifyNoInteractions(transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários do publishTransactionUpdatedEventIfPaid")
    class UpdatedTests {

        @Test
        @DisplayName("Deve publicar o evento com os valores antigos e novos quando estiver PAID")
        void shouldPublishWithOldAndNewValues() {
            Transaction transaction = transaction(StatusTransactionEnum.PAID, null);
            UUID oldAccountId = UUID.randomUUID();
            BigDecimal oldAmount = new BigDecimal("50.00");

            transactionOutboxEventsService.publishTransactionUpdatedEventIfPaid(
                    transaction, oldAccountId, oldAmount, TypeTransactionEnum.INCOME, StatusTransactionEnum.PENDING
            );

            ArgumentCaptor<TransactionUpdatedEvent> captor = ArgumentCaptor.forClass(TransactionUpdatedEvent.class);
            verify(transactionOutbox, times(1)).transactionUpdatedEvent(captor.capture());
            TransactionUpdatedEvent event = captor.getValue();

            assertEquals(transaction.getId(), event.transactionId());
            assertEquals(oldAccountId, event.oldAccountId());
            assertEquals(transaction.getAccountId(), event.newAccountId());
            assertEquals(transaction.getUserId(), event.userId());
            assertEquals(oldAmount, event.oldAmount());
            assertEquals(transaction.getAmount(), event.newAmount());
            assertEquals(TypeTransactionEnum.INCOME, event.oldType());
            assertEquals(TypeTransactionEnum.EXPENSE, event.newType());
            assertEquals(StatusTransactionEnum.PENDING, event.oldStatus());
            assertEquals(StatusTransactionEnum.PAID, event.newStatus());
        }

        @Test
        @DisplayName("Não deve publicar quando a transação não estiver PAID")
        void shouldNotPublishWhenNotPaid() {
            transactionOutboxEventsService.publishTransactionUpdatedEventIfPaid(
                    transaction(StatusTransactionEnum.PENDING, null),
                    UUID.randomUUID(), BigDecimal.TEN, TypeTransactionEnum.EXPENSE, StatusTransactionEnum.PENDING
            );

            verifyNoInteractions(transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários do publishTransactionDeletedEventIfPaid")
    class DeletedTests {

        @Test
        @DisplayName("Deve publicar o evento de exclusão quando estiver PAID")
        void shouldPublishWhenPaid() {
            LocalDateTime date = LocalDateTime.of(2026, 10, 5, 10, 0);
            Transaction transaction = transaction(StatusTransactionEnum.PAID, date);

            transactionOutboxEventsService.publishTransactionDeletedEventIfPaid(transaction);

            ArgumentCaptor<TransactionDeletedAndRestoreEvent> captor =
                    ArgumentCaptor.forClass(TransactionDeletedAndRestoreEvent.class);
            verify(transactionOutbox, times(1)).transactionDeletedEvent(captor.capture());
            assertEquals(transaction.getId(), captor.getValue().transactionId());
            assertEquals(transaction.getAmount(), captor.getValue().amount());
            assertEquals(date, captor.getValue().date());
        }

        @Test
        @DisplayName("Não deve publicar quando a transação não estiver PAID")
        void shouldNotPublishWhenNotPaid() {
            transactionOutboxEventsService.publishTransactionDeletedEventIfPaid(transaction(StatusTransactionEnum.PENDING, null));

            verifyNoInteractions(transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários do publishTransactionRestoreEventIfPaid")
    class RestoreTests {

        @Test
        @DisplayName("Deve publicar o evento de restauração quando estiver PAID")
        void shouldPublishWhenPaid() {
            Transaction transaction = transaction(StatusTransactionEnum.PAID, null);

            transactionOutboxEventsService.publishTransactionRestoreEventIfPaid(transaction);

            ArgumentCaptor<TransactionDeletedAndRestoreEvent> captor =
                    ArgumentCaptor.forClass(TransactionDeletedAndRestoreEvent.class);
            verify(transactionOutbox, times(1)).transactionRestoredEvent(captor.capture());
            assertEquals(transaction.getId(), captor.getValue().transactionId());
            assertEquals(transaction.getUserId(), captor.getValue().userId());
            assertNotNull(captor.getValue().date());
        }

        @Test
        @DisplayName("Não deve publicar quando a transação não estiver PAID")
        void shouldNotPublishWhenNotPaid() {
            transactionOutboxEventsService.publishTransactionRestoreEventIfPaid(transaction(StatusTransactionEnum.FAILED, null));

            verifyNoInteractions(transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários do publishInvoicePaymentCreatedEventIfProcessing")
    class InvoicePaymentCreatedTests {

        @Test
        @DisplayName("Deve publicar no tópico de pagamento de fatura com os dados da transação quando estiver PROCESSING")
        void shouldPublishInvoicePaymentWhenProcessing() {
            Transaction transaction = transaction(StatusTransactionEnum.PROCESSING, LocalDateTime.of(2026, 10, 5, 10, 0));
            transaction.setCreditCardId(UUID.randomUUID());

            transactionOutboxEventsService.publishInvoicePaymentCreatedEventIfProcessing(transaction);

            ArgumentCaptor<TransactionCreatedEvent> captor = ArgumentCaptor.forClass(TransactionCreatedEvent.class);
            verify(transactionOutbox, times(1)).invoicePaymentCreatedEvent(captor.capture());
            verify(transactionOutbox, never()).transactionCreatedEvent(any());

            TransactionCreatedEvent event = captor.getValue();
            assertEquals(transaction.getId(), event.transactionId());
            assertEquals(transaction.getAccountId(), event.accountId());
            assertEquals(transaction.getCreditCardId(), event.creditCardId());
            assertEquals(transaction.getUserId(), event.userId());
            assertEquals(transaction.getAmount(), event.amount());
            assertEquals(TypeTransactionEnum.EXPENSE, event.type());
            assertEquals(StatusTransactionEnum.PROCESSING, event.status());
        }

        @Test
        @DisplayName("Não deve publicar quando a transação não estiver PROCESSING")
        void shouldNotPublishWhenNotProcessing() {
            transactionOutboxEventsService.publishInvoicePaymentCreatedEventIfProcessing(transaction(StatusTransactionEnum.PENDING, null));
            transactionOutboxEventsService.publishInvoicePaymentCreatedEventIfProcessing(transaction(StatusTransactionEnum.FAILED, null));
            transactionOutboxEventsService.publishInvoicePaymentCreatedEventIfProcessing(transaction(StatusTransactionEnum.PAID, null));

            verifyNoInteractions(transactionOutbox);
        }
    }
}
