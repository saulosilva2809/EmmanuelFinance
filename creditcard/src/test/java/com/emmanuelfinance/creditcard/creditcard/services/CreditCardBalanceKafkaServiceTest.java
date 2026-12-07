package com.emmanuelfinance.creditcard.creditcard.services;

import com.emmanuelfinance.creditcard.creditcard.utils.CreditCardBalanceKafkaUtils;
import com.emmanuelfinance.creditcard.creditcard.exceptions.CreditCardDomainException;
import com.emmanuelfinance.creditcard.creditcard.exceptions.CreditCardErrorCode;
import org.junit.jupiter.api.BeforeEach;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.creditcard.creditcard.CreditCard;
import com.emmanuelfinance.creditcard.creditcard.CreditCardRepository;
import com.emmanuelfinance.creditcard.creditcard.CreditCardSelector;
import com.emmanuelfinance.creditcard.CreditCardTestDataBuilder;
import com.emmanuelfinance.creditcard.invoice.InvoiceTestDataBuilder;
import com.emmanuelfinance.creditcard.invoice.services.InvoiceService;
import com.emmanuelfinance.creditcard.outbox.OutboxService;
import com.emmanuelfinance.shared.modules.creditcard.exceptions.CreditCardNotFound;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class CreditCardBalanceKafkaServiceTest {

    @Mock
    private CreditCardSelector creditCardSelector;

    @Mock
    private InvoiceService invoiceService;

    @Mock
    private CreditCardRepository creditCardRepository;

    @Mock
    private ProcessedEventService processedEventService;

    @Mock
    private OutboxService outboxService;

    private CreditCardBalanceKafkaService creditCardBalanceKafkaService;

    // o utils é o de verdade, para o teste cobrir a conta do limite junto com o service
    @BeforeEach
    void createService() {
        creditCardBalanceKafkaService = new CreditCardBalanceKafkaService(
                creditCardSelector, invoiceService, creditCardRepository, outboxService,
                new CreditCardBalanceKafkaUtils(processedEventService));
    }

    private final UUID userId = UUID.randomUUID();

    private CreditCard card(String availableLimit) {
        CreditCard card = CreditCardTestDataBuilder.createEntity(CreditCardTestDataBuilder.createCardDTO(), userId, false);
        card.setAvailableLimit(new BigDecimal(availableLimit));
        return card;
    }

    private TransactionDeletedAndRestoreEvent deletedOrRestoreEvent(UUID cardId, String amount) {
        TransactionDeletedAndRestoreEvent base = InvoiceTestDataBuilder.transactionDeletedAndRestoreEvent(UUID.randomUUID());
        return new TransactionDeletedAndRestoreEvent(
                base.transactionId(), base.accountId(), cardId, userId, new BigDecimal(amount),
                base.installmentsCount(), base.type(), base.status(), base.date(), UUID.randomUUID()
        );
    }

    @Nested
    @DisplayName("Cenários do processTransactionCreate")
    class CreateTests {

        @Test
        @DisplayName("Deve subtrair o valor do limite disponível, salvar e criar/atualizar a fatura")
        void shouldSubtractAmountAndCreateInvoice() {
            CreditCard card = card("1000.00");
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, card.getId(), new BigDecimal("300.00"), 1, LocalDateTime.now()
            );
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            creditCardBalanceKafkaService.processTransactionCreate(event);

            assertEquals(new BigDecimal("700.00"), card.getAvailableLimit());
            InOrder inOrder = inOrder(creditCardRepository, outboxService, invoiceService);
            inOrder.verify(creditCardRepository).saveAndFlush(card);
            inOrder.verify(outboxService).creditCardChanged(card);
            inOrder.verify(invoiceService).findOrCreate(event);
        }

        @Test
        @DisplayName("Deve confirmar a transação só depois de baixar o limite e criar a fatura")
        void shouldConfirmTheTransactionAfterEverythingIsApplied() {
            CreditCard card = card("1000.00");
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, card.getId(), new BigDecimal("300.00"), 1, LocalDateTime.now()
            );
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            creditCardBalanceKafkaService.processTransactionCreate(event);

            InOrder inOrder = inOrder(creditCardRepository, invoiceService, outboxService);
            inOrder.verify(creditCardRepository).saveAndFlush(card);
            inOrder.verify(invoiceService).findOrCreate(event);
            inOrder.verify(outboxService).transactionConfirmed(event.transactionId());
        }

        @Test
        @DisplayName("Não deve confirmar quando o limite não for suficiente")
        void shouldNotConfirmWhenTheLimitIsNotEnough() {
            CreditCard card = card("100.00");
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, card.getId(), new BigDecimal("300.00"), 1, LocalDateTime.now()
            );
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            assertThrows(CreditCardDomainException.class,
                    () -> creditCardBalanceKafkaService.processTransactionCreate(event));

            verify(outboxService, never()).transactionConfirmed(any());
        }

        @Test
        @DisplayName("Não deve confirmar de novo um aviso que já foi tratado")
        void shouldNotConfirmARepeatedEvent() {
            when(processedEventService.alreadyProcessed(any())).thenReturn(true);
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, UUID.randomUUID(), new BigDecimal("300.00"), 1, LocalDateTime.now()
            );

            creditCardBalanceKafkaService.processTransactionCreate(event);

            verify(outboxService, never()).transactionConfirmed(any());
        }

        @Test
        @DisplayName("Deve propagar CreditCardNotFound e não criar fatura quando o cartão não existir")
        void shouldPropagateWhenCardDoesNotExist() {
            UUID cardId = UUID.randomUUID();
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, cardId, BigDecimal.TEN, 1, LocalDateTime.now()
            );
            when(creditCardSelector.getCreditCardByIdForUpdate(cardId)).thenThrow(new CreditCardNotFound());

            assertThrows(CreditCardNotFound.class, () -> creditCardBalanceKafkaService.processTransactionCreate(event));

            verifyNoInteractions(creditCardRepository, invoiceService);
        }
    }

    @Nested
    @DisplayName("Cenários do processTransactionDeletion")
    class DeletionTests {

        @Test
        @DisplayName("Deve devolver o valor ao limite disponível, salvar e ajustar as faturas")
        void shouldGiveAmountBackAndDeleteInvoices() {
            CreditCard card = card("700.00");
            TransactionDeletedAndRestoreEvent event = deletedOrRestoreEvent(card.getId(), "300.00");
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            creditCardBalanceKafkaService.processTransactionDeletion(event);

            assertEquals(new BigDecimal("1000.00"), card.getAvailableLimit());
            InOrder inOrder = inOrder(creditCardRepository, outboxService, invoiceService);
            inOrder.verify(creditCardRepository).saveAndFlush(card);
            inOrder.verify(outboxService).creditCardChanged(card);
            inOrder.verify(invoiceService).delete(event);
        }
    }

    @Nested
    @DisplayName("Cenários do processTransactionRestore")
    class RestoreTests {

        @Test
        @DisplayName("Deve subtrair o valor do limite disponível, salvar e restaurar as faturas")
        void shouldSubtractAmountAndRestoreInvoices() {
            CreditCard card = card("1000.00");
            TransactionDeletedAndRestoreEvent event = deletedOrRestoreEvent(card.getId(), "300.00");
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            creditCardBalanceKafkaService.processTransactionRestore(event);

            assertEquals(new BigDecimal("700.00"), card.getAvailableLimit());
            InOrder inOrder = inOrder(creditCardRepository, outboxService, invoiceService);
            inOrder.verify(creditCardRepository).saveAndFlush(card);
            inOrder.verify(outboxService).creditCardChanged(card);
            inOrder.verify(invoiceService).restore(event);
        }

        @Test
        @DisplayName("Deve propagar o erro e não restaurar faturas quando o cartão não existir")
        void shouldPropagateWhenCardDoesNotExist() {
            UUID cardId = UUID.randomUUID();
            TransactionDeletedAndRestoreEvent event = deletedOrRestoreEvent(cardId, "10.00");
            when(creditCardSelector.getCreditCardByIdForUpdate(cardId)).thenThrow(new CreditCardNotFound());

            assertThrows(CreditCardNotFound.class, () -> creditCardBalanceKafkaService.processTransactionRestore(event));

            verifyNoInteractions(creditCardRepository, invoiceService);
        }
    }

    @Nested
    @DisplayName("Cenários de limite insuficiente")
    class NotEnoughLimit {

        private void assertRefused(org.junit.jupiter.api.function.Executable executable) {
            CreditCardDomainException exception = assertThrows(CreditCardDomainException.class, executable);
            assertEquals(CreditCardErrorCode.INSUFFICIENT_LIMIT, exception.getErrorCode());
        }

        @Test
        @DisplayName("Deve recusar a compra maior que o limite sem salvar nem criar fatura")
        void shouldRefuseAPurchaseAboveTheLimit() {
            CreditCard card = card("100.00");
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, card.getId(), new BigDecimal("100.01"), 1, LocalDateTime.now());
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            assertRefused(() -> creditCardBalanceKafkaService.processTransactionCreate(event));

            assertEquals(new BigDecimal("100.00"), card.getAvailableLimit());
            verifyNoInteractions(creditCardRepository, outboxService, invoiceService);
        }

        @Test
        @DisplayName("Deve aceitar a compra que usa todo o limite")
        void shouldAcceptAPurchaseEqualToTheLimit() {
            CreditCard card = card("100.00");
            TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                    userId, card.getId(), new BigDecimal("100.00"), 1, LocalDateTime.now());
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            creditCardBalanceKafkaService.processTransactionCreate(event);

            assertEquals(new BigDecimal("0.00"), card.getAvailableLimit());
        }

        @Test
        @DisplayName("Deve recusar a restauração de uma compra que não cabe no limite")
        void shouldRefuseARestoreAboveTheLimit() {
            CreditCard card = card("100.00");
            TransactionDeletedAndRestoreEvent event = deletedOrRestoreEvent(card.getId(), "300.00");
            when(creditCardSelector.getCreditCardByIdForUpdate(card.getId())).thenReturn(card);

            assertRefused(() -> creditCardBalanceKafkaService.processTransactionRestore(event));

            verifyNoInteractions(creditCardRepository, outboxService, invoiceService);
        }
    }

    @Test
    @DisplayName("Não deve mexer no limite nem na fatura quando o aviso já foi processado")
    void shouldIgnoreARepeatedEvent() {
        TransactionCreatedEvent event = InvoiceTestDataBuilder.transactionCreatedEvent(
                userId, UUID.randomUUID(), BigDecimal.TEN, 1, LocalDateTime.now());
        when(processedEventService.alreadyProcessed(event.eventId())).thenReturn(true);

        creditCardBalanceKafkaService.processTransactionCreate(event);

        verifyNoInteractions(creditCardSelector, creditCardRepository, outboxService, invoiceService);
    }
}
