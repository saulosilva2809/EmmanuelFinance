package com.emmanuelfinance.transaction.transaction.outbox;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Deve conferir o status e montar os avisos da transação")
class TransactionOutboxUtilsTest {

    private final TransactionOutboxUtils utils = new TransactionOutboxUtils();

    private Transaction transaction(StatusTransactionEnum status, LocalDateTime date) {
        Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
        transaction.setStatus(status);
        transaction.setDate(date);
        return transaction;
    }

    @Test
    @DisplayName("Deve dizer se a transação está processando ou paga")
    void shouldTellTheStatus() {
        assertTrue(utils.isProcessing(transaction(StatusTransactionEnum.PROCESSING, null)));
        assertFalse(utils.isProcessing(transaction(StatusTransactionEnum.PENDING, null)));
        assertTrue(utils.isPaid(transaction(StatusTransactionEnum.PAID, null)));
        assertFalse(utils.isPaid(transaction(StatusTransactionEnum.FAILED, null)));
    }

    @Test
    @DisplayName("Deve montar o aviso de criação com os dados da transação e um eventId novo")
    void shouldBuildTheCreatedEvent() {
        LocalDateTime date = LocalDateTime.of(2026, 10, 5, 10, 0);
        Transaction transaction = transaction(StatusTransactionEnum.PROCESSING, date);
        transaction.setCreditCardId(UUID.randomUUID());

        TransactionCreatedEvent event = utils.createdEvent(transaction);

        assertEquals(transaction.getId(), event.transactionId());
        assertEquals(transaction.getAccountId(), event.accountId());
        assertEquals(transaction.getCreditCardId(), event.creditCardId());
        assertEquals(transaction.getUserId(), event.userId());
        assertEquals(transaction.getAmount(), event.amount());
        assertEquals(transaction.getInstallmentsCount(), event.installmentsCount());
        assertEquals(TypeTransactionEnum.EXPENSE, event.type());
        assertEquals(StatusTransactionEnum.PROCESSING, event.status());
        assertEquals(date, event.date());
        assertNotNull(event.eventId());
        assertNotEquals(event.eventId(), utils.createdEvent(transaction).eventId());
    }

    @Test
    @DisplayName("Deve levar a data passada da transação, que decide a fatura da compra")
    void shouldKeepAPastDate() {
        LocalDateTime past = LocalDateTime.now().minusMonths(2);

        assertEquals(past, utils.createdEvent(transaction(StatusTransactionEnum.PROCESSING, past)).date());
    }

    @Test
    @DisplayName("Deve usar a data de agora quando a transação antiga não tem data")
    void shouldUseNowWhenThereIsNoDate() {
        LocalDateTime before = LocalDateTime.now();

        LocalDateTime date = utils.createdEvent(transaction(StatusTransactionEnum.PROCESSING, null)).date();

        assertNotNull(date);
        assertFalse(date.isBefore(before));
    }

    @Test
    @DisplayName("Deve montar o aviso de exclusão e restauração com os dados da transação")
    void shouldBuildTheDeletedAndRestoreEvent() {
        LocalDateTime date = LocalDateTime.of(2026, 10, 5, 10, 0);
        Transaction transaction = transaction(StatusTransactionEnum.PAID, date);

        TransactionDeletedAndRestoreEvent event = utils.deletedAndRestoreEvent(transaction);

        assertEquals(transaction.getId(), event.transactionId());
        assertEquals(transaction.getAccountId(), event.accountId());
        assertEquals(transaction.getUserId(), event.userId());
        assertEquals(transaction.getAmount(), event.amount());
        assertEquals(StatusTransactionEnum.PAID, event.status());
        assertEquals(date, event.date());
        assertNotNull(event.eventId());
    }
}
