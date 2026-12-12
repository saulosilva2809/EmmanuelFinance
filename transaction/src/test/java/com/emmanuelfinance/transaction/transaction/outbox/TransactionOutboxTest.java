package com.emmanuelfinance.transaction.transaction.outbox;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentFailedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionUpdatedEvent;
import com.emmanuelfinance.transaction.outbox.OutboxEvent;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.outbox.OutboxService;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.outbox.enums.TransactionEventOutboxEventType;
import com.emmanuelfinance.transaction.transaction.outbox.enums.TransactionOutboxEventType;
import com.emmanuelfinance.transaction.transaction.query.TransactionDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("Deve registrar a foto e os avisos da transação no outbox")
class TransactionOutboxTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxService outboxService = mock(OutboxService.class);
    private final TransactionOutbox transactionOutbox = new TransactionOutbox(
            outboxService, new OutboxEventFactory(objectMapper), Mappers.getMapper(TransactionMapper.class),
            new TransactionOutboxUtils());

    private Transaction transaction(StatusTransactionEnum status) {
        Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
        transaction.setStatus(status);
        return transaction;
    }

    private List<OutboxEvent> registeredRows(int expected) {
        ArgumentCaptor<OutboxEvent> rows = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxService, times(expected)).register(rows.capture());
        return rows.getAllValues();
    }

    private TransactionDocument snapshot(OutboxEvent row) throws Exception {
        assertEquals(TransactionOutboxEventType.TRANSACTION_CHANGED.name(), row.getType().name());
        return objectMapper.treeToValue(row.getPayload(), TransactionDocument.class);
    }

    @Test
    @DisplayName("Deve montar a foto com a transação inteira")
    void shouldBuildTheSnapshotWithTheWholeTransaction() throws Exception {
        Transaction transaction = transaction(StatusTransactionEnum.PAID);

        transactionOutbox.transactionChanged(transaction);
        OutboxEvent row = registeredRows(1).get(0);

        assertEquals(transaction.getId().toString(), row.getAggregateId());
        assertNotNull(row.getCreatedAt());
        TransactionDocument snapshot = snapshot(row);
        assertEquals(transaction.getId(), snapshot.getId());
        assertEquals(transaction.getUserId(), snapshot.getUserId());
        assertEquals(transaction.getAccountId(), snapshot.getAccountId());
        assertEquals(transaction.getCategoryId(), snapshot.getCategoryId());
        assertEquals(transaction.getDescription(), snapshot.getDescription());
        assertEquals(0, transaction.getAmount().compareTo(snapshot.getAmount()));
        assertEquals(transaction.getStatus(), snapshot.getStatus());
        assertEquals(transaction.getType(), snapshot.getType());
        assertEquals(transaction.isScheduled(), snapshot.isScheduled());
        assertFalse(snapshot.isDeleted());
    }

    @Nested
    @DisplayName("Deve tratar a criação")
    class CreatedTests {

        @Test
        @DisplayName("Deve gravar a foto e o aviso de criação quando a transação está PROCESSING")
        void shouldRegisterTheSnapshotAndTheEventWhenProcessing() throws Exception {
            Transaction transaction = transaction(StatusTransactionEnum.PROCESSING);

            transactionOutbox.transactionCreated(transaction);
            List<OutboxEvent> rows = registeredRows(2);

            assertFalse(snapshot(rows.get(0)).isDeleted());
            assertEquals(TransactionEventOutboxEventType.TRANSACTION_CREATED.name(), rows.get(1).getType().name());
            assertEquals(transaction.getId().toString(), rows.get(1).getAggregateId());
            TransactionCreatedEvent event = objectMapper.treeToValue(rows.get(1).getPayload(), TransactionCreatedEvent.class);
            assertEquals(transaction.getId(), event.transactionId());
            assertNotNull(event.eventId());
        }

        @Test
        @DisplayName("Deve gravar só a foto quando a transação está PENDING, PAID ou FAILED")
        void shouldRegisterOnlyTheSnapshotWhenNotProcessing() throws Exception {
            transactionOutbox.transactionCreated(transaction(StatusTransactionEnum.PENDING));
            transactionOutbox.transactionCreated(transaction(StatusTransactionEnum.PAID));
            transactionOutbox.transactionCreated(transaction(StatusTransactionEnum.FAILED));

            for (OutboxEvent row : registeredRows(3)) {
                snapshot(row);
            }
        }

        @Test
        @DisplayName("Deve mandar o pagamento de fatura no tipo dele, e não no de criação")
        void shouldRegisterTheInvoicePaymentInItsOwnType() throws Exception {
            Transaction transaction = transaction(StatusTransactionEnum.PROCESSING);
            transaction.setCreditCardId(UUID.randomUUID());

            transactionOutbox.invoicePaymentCreated(transaction);
            List<OutboxEvent> rows = registeredRows(2);

            snapshot(rows.get(0));
            assertEquals(TransactionEventOutboxEventType.INVOICE_PAYMENT_CREATED.name(), rows.get(1).getType().name());
            TransactionCreatedEvent event = objectMapper.treeToValue(rows.get(1).getPayload(), TransactionCreatedEvent.class);
            assertEquals(transaction.getCreditCardId(), event.creditCardId());
        }

        @Test
        @DisplayName("Não deve avisar o pagamento de fatura que não está PROCESSING")
        void shouldNotWarnAnInvoicePaymentThatIsNotProcessing() throws Exception {
            transactionOutbox.invoicePaymentCreated(transaction(StatusTransactionEnum.FAILED));

            snapshot(registeredRows(1).get(0));
        }
    }

    @Nested
    @DisplayName("Deve tratar a alteração")
    class UpdatedTests {

        @Test
        @DisplayName("Deve gravar a foto e o aviso com os valores antigos e novos quando está PAID")
        void shouldRegisterTheEventWithOldAndNewValuesWhenPaid() throws Exception {
            Transaction transaction = transaction(StatusTransactionEnum.PAID);
            UUID oldAccountId = UUID.randomUUID();
            BigDecimal oldAmount = new BigDecimal("50.00");

            transactionOutbox.transactionUpdated(
                    transaction, oldAccountId, oldAmount, TypeTransactionEnum.INCOME, StatusTransactionEnum.PENDING);
            List<OutboxEvent> rows = registeredRows(2);

            snapshot(rows.get(0));
            assertEquals(TransactionEventOutboxEventType.TRANSACTION_UPDATED.name(), rows.get(1).getType().name());
            TransactionUpdatedEvent event = objectMapper.treeToValue(rows.get(1).getPayload(), TransactionUpdatedEvent.class);
            assertEquals(transaction.getId(), event.transactionId());
            assertEquals(oldAccountId, event.oldAccountId());
            assertEquals(transaction.getAccountId(), event.newAccountId());
            assertEquals(transaction.getUserId(), event.userId());
            assertEquals(0, oldAmount.compareTo(event.oldAmount()));
            assertEquals(0, transaction.getAmount().compareTo(event.newAmount()));
            assertEquals(TypeTransactionEnum.INCOME, event.oldType());
            assertEquals(TypeTransactionEnum.EXPENSE, event.newType());
            assertEquals(StatusTransactionEnum.PENDING, event.oldStatus());
            assertEquals(StatusTransactionEnum.PAID, event.newStatus());
            assertNotNull(event.eventId());
        }

        @Test
        @DisplayName("Deve gravar só a foto quando a transação não está PAID")
        void shouldRegisterOnlyTheSnapshotWhenNotPaid() throws Exception {
            transactionOutbox.transactionUpdated(transaction(StatusTransactionEnum.PENDING),
                    UUID.randomUUID(), BigDecimal.TEN, TypeTransactionEnum.EXPENSE, StatusTransactionEnum.PENDING);

            snapshot(registeredRows(1).get(0));
        }
    }

    @Nested
    @DisplayName("Deve tratar a exclusão e a restauração")
    class DeletedAndRestoredTests {

        @Test
        @DisplayName("Deve marcar a foto como excluída e avisar a exclusão quando está PAID")
        void shouldMarkTheSnapshotAndWarnTheDeletionWhenPaid() throws Exception {
            Transaction transaction = transaction(StatusTransactionEnum.PAID);

            transactionOutbox.transactionDeleted(transaction);
            List<OutboxEvent> rows = registeredRows(2);

            assertTrue(snapshot(rows.get(0)).isDeleted());
            assertEquals(TransactionEventOutboxEventType.TRANSACTION_DELETED.name(), rows.get(1).getType().name());
            TransactionDeletedAndRestoreEvent event =
                    objectMapper.treeToValue(rows.get(1).getPayload(), TransactionDeletedAndRestoreEvent.class);
            assertEquals(transaction.getId(), event.transactionId());
        }

        @Test
        @DisplayName("Deve marcar a foto como excluída sem avisar quando a transação não está PAID")
        void shouldOnlyMarkTheSnapshotWhenNotPaid() throws Exception {
            transactionOutbox.transactionDeleted(transaction(StatusTransactionEnum.PENDING));

            assertTrue(snapshot(registeredRows(1).get(0)).isDeleted());
        }

        @Test
        @DisplayName("Deve tirar a marca de excluída da foto e avisar a restauração quando está PAID")
        void shouldUnmarkTheSnapshotAndWarnTheRestoreWhenPaid() throws Exception {
            Transaction transaction = transaction(StatusTransactionEnum.PAID);
            transaction.setDeleted(true);

            transactionOutbox.transactionRestored(transaction);
            List<OutboxEvent> rows = registeredRows(2);

            assertFalse(snapshot(rows.get(0)).isDeleted());
            assertEquals(TransactionEventOutboxEventType.TRANSACTION_RESTORED.name(), rows.get(1).getType().name());
        }

        @Test
        @DisplayName("Não deve avisar a restauração quando a transação não está PAID")
        void shouldNotWarnTheRestoreWhenNotPaid() throws Exception {
            transactionOutbox.transactionRestored(transaction(StatusTransactionEnum.FAILED));

            assertFalse(snapshot(registeredRows(1).get(0)).isDeleted());
        }
    }

    @Nested
    @DisplayName("Deve tratar a confirmação, a compensação e a falha do pagamento")
    class ChangedTests {

        @Test
        @DisplayName("Deve gravar só a foto, mesmo com a transação paga, para o valor não andar de novo")
        void shouldRegisterOnlyTheSnapshotEvenWhenPaid() throws Exception {
            transactionOutbox.transactionChanged(transaction(StatusTransactionEnum.PAID));

            snapshot(registeredRows(1).get(0));
        }

        @Test
        @DisplayName("Deve levar para a foto a marca de excluída que está na transação")
        void shouldKeepTheDeletedMarkOfTheTransaction() throws Exception {
            Transaction transaction = transaction(StatusTransactionEnum.FAILED);
            transaction.setDeleted(true);

            transactionOutbox.transactionChanged(transaction);

            assertTrue(snapshot(registeredRows(1).get(0)).isDeleted());
        }

        @Test
        @DisplayName("Deve registrar o aviso de falha do pagamento de fatura com o eventId dele")
        void shouldRegisterTheInvoicePaymentFailure() throws Exception {
            InvoicePaymentFailedEvent event = new InvoicePaymentFailedEvent(
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("100.00"));

            transactionOutbox.invoicePaymentFailedEvent(event);
            OutboxEvent row = registeredRows(1).get(0);

            assertEquals(TransactionEventOutboxEventType.INVOICE_PAYMENT_FAILED.name(), row.getType().name());
            assertEquals(event.eventId().toString(), row.getAggregateId());
            assertEquals(event.invoiceId(),
                    objectMapper.treeToValue(row.getPayload(), InvoicePaymentFailedEvent.class).invoiceId());
        }
    }
}
