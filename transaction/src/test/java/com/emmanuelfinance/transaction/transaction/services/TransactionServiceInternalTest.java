package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.category.CategoryClientCacheService;
import com.emmanuelfinance.shared.modules.category.dtos.CategorySummaryDTO;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.dtos.TransactionSummaryDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.exceptions.TransactionNotFound;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.IdempotencyDataDTO;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import com.emmanuelfinance.transaction.transaction.services.IdempotencyService;
import com.emmanuelfinance.transaction.transaction.services.TransactionOutboxEventsService;
import com.emmanuelfinance.transaction.transaction.services.TransactionServiceInternal;
import com.emmanuelfinance.shared.security.SecurityUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TransactionServiceInternalTest {

    @Mock
    private TransactionSelector transactionSelector;

    @Mock
    private CategoryClientCacheService categoryClientCacheService;

    @Mock
    private TransactionMapper transactionMapper;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private TransactionOutboxEventsService transactionOutboxEventsService;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private TransactionOutbox transactionOutbox;

    @Mock
    private SecurityUtils securityUtils;

    @InjectMocks
    private TransactionServiceInternal transactionServiceInternal;

    // regra: o serviço interno lê do postgres, que é a fonte da verdade. o mongo pode estar atrasado.
    // se isto falhar, alguém ligou o serviço interno ao lado de leitura
    @Test
    @DisplayName("Não deve depender de nenhuma classe do lado de leitura (Mongo)")
    void shouldNotDependOnTheMongoReadModel() {
        boolean dependsOnReadModel = Arrays.stream(TransactionServiceInternal.class.getDeclaredFields())
                .anyMatch(field -> field.getType().getPackageName().endsWith(".query"));

        assertFalse(dependsOnReadModel);
    }

    @Nested
    @DisplayName("Cenários do isCategoryUsed")
    class IsCategoryUsedTests {

        @Test
        @DisplayName("Deve perguntar ao banco pela categoria e pela pessoa logada")
        void shouldCheckTheCategoryOfTheCurrentUser() {
            UUID userId = UUID.randomUUID();
            UUID categoryId = UUID.randomUUID();
            when(securityUtils.getCurrentUserId()).thenReturn(userId);
            when(transactionRepository.existsByCategoryIdAndUserId(categoryId, userId)).thenReturn(true);

            assertTrue(transactionServiceInternal.isCategoryUsed(categoryId));
        }

        @Test
        @DisplayName("Deve retornar false quando a categoria não tiver uso")
        void shouldReturnFalseWhenNotUsed() {
            UUID userId = UUID.randomUUID();
            UUID categoryId = UUID.randomUUID();
            when(securityUtils.getCurrentUserId()).thenReturn(userId);
            when(transactionRepository.existsByCategoryIdAndUserId(categoryId, userId)).thenReturn(false);

            assertFalse(transactionServiceInternal.isCategoryUsed(categoryId));
        }
    }

    @Nested
    @DisplayName("Cenários do getSummaryDTO")
    class GetSummaryTests {

        @Test
        @DisplayName("Deve montar o resumo da transação com a categoria")
        void shouldBuildSummary() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
            CategorySummaryDTO category = TransactionTestDataBuilder.categorySummaryDTO(transaction.getCategoryId());

            when(transactionSelector.getTransactionById(transaction.getId())).thenReturn(transaction);
            when(categoryClientCacheService.getCategorySummaryDTO(transaction.getCategoryId())).thenReturn(category);

            TransactionSummaryDTO result = transactionServiceInternal.getSummaryDTO(transaction.getId());

            assertEquals(category, result.category());
            assertEquals(transaction.getAmount(), result.amount());
            assertEquals(transaction.getStatus(), result.status());
            assertEquals(transaction.getType(), result.type());
        }

        @Test
        @DisplayName("Deve retornar o resumo sem categoria para transação sem categoria (pagamento de fatura)")
        void shouldBuildSummaryWithoutCategory() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(UUID.randomUUID());
            transaction.setCategoryId(null);
            when(transactionSelector.getTransactionById(transaction.getId())).thenReturn(transaction);

            TransactionSummaryDTO result = transactionServiceInternal.getSummaryDTO(transaction.getId());

            assertNull(result.category());
            assertEquals(transaction.getAmount(), result.amount());
            verifyNoInteractions(categoryClientCacheService);
        }

        @Test
        @DisplayName("Deve propagar TransactionNotFound quando a transação não existir")
        void shouldPropagateTransactionNotFound() {
            UUID id = UUID.randomUUID();
            when(transactionSelector.getTransactionById(id)).thenThrow(new TransactionNotFound());

            assertThrows(TransactionNotFound.class, () -> transactionServiceInternal.getSummaryDTO(id));

            verifyNoInteractions(categoryClientCacheService);
        }
    }

    @Nested
    @DisplayName("Cenários do createTransactionRelatedToInvoicePayment")
    class InvoicePaymentTransactionTests {

        private final UUID userId = UUID.randomUUID();
        private final UUID invoiceId = UUID.randomUUID();
        private final UUID paymentId = UUID.randomUUID();

        private InvoicePaymentDTO payment() {
            return new InvoicePaymentDTO(
                    UUID.randomUUID(), userId, UUID.randomUUID(), "Cartão C6",
                    invoiceId, 3, 2026, new BigDecimal("450.75"), paymentId
            );
        }

        @Test
        @DisplayName("Deve criar a despesa processando com os dados do pagamento e registrar a foto e o aviso no Outbox")
        void shouldCreateProcessingExpenseAndPublishEvent() {
            InvoicePaymentDTO payment = payment();
            when(idempotencyService.generateKey(IdempotencyDataDTO.builder().userId(userId).referenceId(paymentId).build())).thenReturn("chave-fatura");
            when(transactionRepository.existsByIdempotencyKey("chave-fatura")).thenReturn(false);
            when(transactionMapper.toEntity(any(CreateTransactionDTO.class))).thenAnswer(invocation ->
                    TransactionTestDataBuilder.entityFromDTO(invocation.getArgument(0))
            );

            transactionServiceInternal.createTransactionRelatedToInvoicePayment(payment);

            ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
            InOrder inOrder = inOrder(transactionRepository, transactionOutbox, transactionOutboxEventsService);
            inOrder.verify(transactionRepository).save(captor.capture());
            inOrder.verify(transactionOutbox).transactionChanged(captor.getValue());
            inOrder.verify(transactionOutboxEventsService).publishInvoicePaymentCreatedEventIfProcessing(captor.getValue());

            Transaction saved = captor.getValue();
            assertEquals(userId, saved.getUserId());
            assertEquals(payment.accountId(), saved.getAccountId());
            assertEquals(payment.creditCardId(), saved.getCreditCardId());
            assertEquals(new BigDecimal("450.75"), saved.getAmount());
            assertEquals(TypeTransactionEnum.EXPENSE, saved.getType());
            assertEquals(StatusTransactionEnum.PROCESSING, saved.getStatus());
            assertEquals("chave-fatura", saved.getIdempotencyKey());
            assertNull(saved.getCategoryId());
            assertFalse(saved.isScheduled());
        }

        @Test
        @DisplayName("Deve descrever a transação com o mês, o ano e o nome do cartão")
        void shouldBuildTheDescriptionWithMonthYearAndCardName() {
            when(idempotencyService.generateKey(IdempotencyDataDTO.builder().userId(userId).referenceId(paymentId).build())).thenReturn("chave-fatura");
            when(transactionMapper.toEntity(any(CreateTransactionDTO.class))).thenAnswer(invocation ->
                    TransactionTestDataBuilder.entityFromDTO(invocation.getArgument(0))
            );

            transactionServiceInternal.createTransactionRelatedToInvoicePayment(payment());

            ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository).save(captor.capture());
            String description = captor.getValue().getDescription();
            assertTrue(description.contains("03/2026"), description);
            assertTrue(description.contains("Cartão C6"), description);
            assertFalse(description.contains("{}"), description);
        }

        @Test
        @DisplayName("Não deve criar outra transação quando o pagamento da fatura já foi processado")
        void shouldIgnoreAlreadyProcessedPayment() {
            when(idempotencyService.generateKey(IdempotencyDataDTO.builder().userId(userId).referenceId(paymentId).build())).thenReturn("chave-fatura");
            when(transactionRepository.existsByIdempotencyKey("chave-fatura")).thenReturn(true);

            transactionServiceInternal.createTransactionRelatedToInvoicePayment(payment());

            verify(transactionRepository, never()).save(any(Transaction.class));
            verifyNoInteractions(transactionOutbox, transactionOutboxEventsService, transactionMapper);
        }
    }

    @Test
    @DisplayName("Deve guardar a fatura na transação do pagamento, para poder desfazê-lo")
    void shouldKeepTheInvoiceOfThePayment() {
        InvoicePaymentDTO payment = new InvoicePaymentDTO(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Cartão", UUID.randomUUID(), 10, 2026, java.math.BigDecimal.TEN, UUID.randomUUID());
        org.mockito.Mockito.when(transactionMapper.toEntity(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new Transaction());

        transactionServiceInternal.createTransactionRelatedToInvoicePayment(payment);

        org.mockito.Mockito.verify(transactionRepository).save(org.mockito.ArgumentMatchers.argThat(
                transaction -> payment.invoiceId().equals(transaction.getInvoiceId())));
    }
}
