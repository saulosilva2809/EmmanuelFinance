package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.config.exceptions.APIException;
import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.exceptions.AccountNotFound;
import com.emmanuelfinance.shared.modules.category.CategoryClientCacheService;
import com.emmanuelfinance.shared.modules.creditcard.CreditCardClient;
import com.emmanuelfinance.shared.modules.creditcard.CreditCardClientCacheService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.exceptions.TransactionNotFound;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.IdempotencyDataDTO;
import com.emmanuelfinance.transaction.transaction.dtos.ResponseTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.UpdateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionDomainException;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionErrorCode;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import com.emmanuelfinance.transaction.transaction.services.IdempotencyService;
import com.emmanuelfinance.transaction.transaction.services.TransactionOutboxEventsService;
import com.emmanuelfinance.transaction.transaction.services.TransactionService;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidator;
import com.emmanuelfinance.transaction.transaction.services.scheduler.TransactionSchedulerService;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidatorUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * O {@link TransactionValidator} expõe {@code create/update/restore} como campos finais inicializados
 * no construtor, então um mock dele deixaria esses campos nulos. Por isso usamos o validator real, alimentado
 * por mocks dos clients externos, e montamos o service manualmente.
 */
@ExtendWith(MockitoExtension.class)
public class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private SecurityUtils securityUtils;

    @Mock
    private TransactionMapper transactionMapper;

    @Mock
    private TransactionSelector transactionSelector;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private TransactionOutboxEventsService transactionOutboxEventsService;

    @Mock
    private TransactionSchedulerService transactionSchedulerService;

    @Mock
    private AccountOwnershipValidator accountOwnershipValidator;

    @Mock
    private CategoryClientCacheService categoryClientCacheService;

    @Mock
    private CreditCardClientCacheService creditCardClientCacheService;

    @Mock
    private TransactionOutbox transactionOutbox;

    @Mock
    private AccountClient accountClient;

    @Mock
    private CreditCardClient creditCardClient;

    private TransactionService transactionService;

    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TransactionValidator validator = new TransactionValidator(new TransactionValidatorUtils(
                accountOwnershipValidator, categoryClientCacheService, creditCardClientCacheService,
                accountClient, creditCardClient
        ));

        transactionService = new TransactionService(
                transactionRepository,
                securityUtils,
                transactionMapper,
                transactionSelector,
                idempotencyService,
                validator,
                transactionOutboxEventsService,
                transactionSchedulerService,
                transactionOutbox
        );
    }

    private void assertDomainError(TransactionErrorCode expected, org.junit.jupiter.api.function.Executable executable) {
        APIException exception = assertThrows(TransactionDomainException.class, executable);
        assertEquals(expected.getStatus(), exception.getStatus());
        assertEquals(expected.getMessage(), exception.getMessage());
    }

    /** Conta com saldo suficiente para os cenários que não testam saldo. */
    private void stubAccountBalance(UUID accountId) {
        when(accountClient.getAccountSummaryInternal(accountId)).thenReturn(
                TransactionTestDataBuilder.accountSummaryInternalDTO(accountId, new BigDecimal("1000.00"))
        );
    }

    private void stubCategory(UUID categoryId, TypeTransactionEnum type) {
        when(categoryClientCacheService.getCategoryInternalSummaryDTO(categoryId))
                .thenReturn(TransactionTestDataBuilder.categoryInternalSummaryDTO(categoryId, type));
    }

    /** Faz o save devolver a própria entidade, gerando id quando ainda não houver. */
    private void stubSaveReturningArgument() {
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(invocation -> {
            Transaction transaction = invocation.getArgument(0);
            if (transaction.getId() == null) {
                transaction.setId(UUID.randomUUID());
            }
            return transaction;
        });
    }

    // os dados que entram na chave da criação: quem, em qual conta, quanto, quando e a descrição
    private IdempotencyDataDTO keyDataOf(UUID userId, CreateTransactionDTO dto) {
        return IdempotencyDataDTO.builder()
                .userId(userId)
                .accountId(dto.accountId())
                .categoryId(dto.categoryId())
                .creditCardId(dto.creditCardId())
                .amount(dto.amount())
                .date(dto.date())
                .description(dto.description())
                .build();
    }

    @Nested
    @DisplayName("Cenários do create")
    class CreateTests {

        private final UUID accountId = UUID.randomUUID();
        private final UUID categoryId = UUID.randomUUID();

        private void stubHappyPath(CreateTransactionDTO dto) {
            when(securityUtils.getCurrentUserId()).thenReturn(userId);
            stubCategory(categoryId, dto.type());
            stubAccountBalance(accountId);
            when(idempotencyService.generateKey(keyDataOf(userId, dto))).thenReturn("chave-123");
            when(transactionMapper.toEntity(dto)).thenReturn(TransactionTestDataBuilder.entityFromDTO(dto));
            stubSaveReturningArgument();
            when(transactionMapper.toResponseDTO(any(Transaction.class)))
                    .thenAnswer(invocation -> TransactionTestDataBuilder.responseDTO(invocation.getArgument(0)));
        }

        @Test
        @DisplayName("Deve criar transação não agendada como PROCESSING, sem agendar, e publicar o evento")
        void shouldCreateProcessingTransaction() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);
            stubHappyPath(dto);

            ResponseTransactionDTO response = transactionService.create(dto);

            ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository, times(1)).save(captor.capture());
            Transaction saved = captor.getValue();

            assertEquals(userId, saved.getUserId());
            assertEquals("chave-123", saved.getIdempotencyKey());
            assertEquals(StatusTransactionEnum.PROCESSING, saved.getStatus());
            assertEquals(saved.getId(), response.id());

            verify(idempotencyService, times(1)).validateAndLock("chave-123");
            verify(transactionOutbox, times(1)).transactionChanged(saved);
            verify(transactionOutboxEventsService, times(1)).publishTransactionCreatedEventIfProcessing(saved);
            verifyNoInteractions(transactionSchedulerService);
        }

        @Test
        @DisplayName("Deve usar a data de agora quando nenhuma for informada, sem colocá-la na chave de bloqueio")
        void shouldUseNowWithoutPuttingItInTheKey() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);
            stubHappyPath(dto);
            LocalDateTime before = LocalDateTime.now();

            transactionService.create(dto);

            ArgumentCaptor<IdempotencyDataDTO> key = ArgumentCaptor.forClass(IdempotencyDataDTO.class);
            verify(idempotencyService).generateKey(key.capture());
            assertNull(key.getValue().date());
            ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository).save(saved.capture());
            assertFalse(saved.getValue().getDate().isBefore(before));
        }

        @Test
        @DisplayName("Deve guardar a data passada informada e usá-la na chave de bloqueio")
        void shouldKeepAPastDateAndPutItInTheKey() {
            LocalDateTime past = LocalDateTime.now().minusDays(3);
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(
                    accountId, categoryId, null, BigDecimal.TEN, 1, false, past, TypeTransactionEnum.EXPENSE
            );
            stubHappyPath(dto);

            transactionService.create(dto);

            ArgumentCaptor<IdempotencyDataDTO> key = ArgumentCaptor.forClass(IdempotencyDataDTO.class);
            verify(idempotencyService).generateKey(key.capture());
            assertEquals(past, key.getValue().date());
            ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository).save(saved.capture());
            assertEquals(past, saved.getValue().getDate());
            verifyNoInteractions(transactionSchedulerService);
        }

        @Test
        @DisplayName("Deve criar transação agendada como PENDING e agendar a execução")
        void shouldCreateScheduledTransaction() {
            LocalDateTime date = LocalDateTime.now().plusDays(2);
            CreateTransactionDTO dto = TransactionTestDataBuilder.scheduledDTO(accountId, categoryId, date);
            stubHappyPath(dto);

            transactionService.create(dto);

            ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
            verify(transactionRepository).save(captor.capture());
            Transaction saved = captor.getValue();

            assertEquals(StatusTransactionEnum.PENDING, saved.getStatus());
            verify(transactionSchedulerService, times(1)).schedule(saved.getId(), date);
            verify(transactionOutbox, times(1)).transactionChanged(saved);
            verify(transactionOutboxEventsService, times(1)).publishTransactionCreatedEventIfProcessing(saved);
        }

        @Test
        @DisplayName("Não deve salvar nem publicar quando a validação falhar")
        void shouldNotSaveWhenValidationFails() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);
            when(securityUtils.getCurrentUserId()).thenReturn(userId);
            doThrow(new AccountNotFound()).when(accountOwnershipValidator).validate(accountId);

            assertThrows(AccountNotFound.class, () -> transactionService.create(dto));

            verifyNoInteractions(idempotencyService, transactionRepository, transactionOutboxEventsService, transactionSchedulerService);
        }

        @Test
        @DisplayName("Não deve salvar quando a transação já tiver sido feita (idempotência)")
        void shouldNotSaveWhenTransactionAlreadyExists() {
            CreateTransactionDTO dto = TransactionTestDataBuilder.createDTO(accountId, categoryId);
            when(securityUtils.getCurrentUserId()).thenReturn(userId);
            stubCategory(categoryId, TypeTransactionEnum.EXPENSE);
            stubAccountBalance(accountId);
            when(idempotencyService.generateKey(keyDataOf(userId, dto))).thenReturn("chave-123");
            doThrow(new TransactionDomainException(TransactionErrorCode.TRANSACTION_ALREADY_EXISTS))
                    .when(idempotencyService).validateAndLock("chave-123");

            assertDomainError(TransactionErrorCode.TRANSACTION_ALREADY_EXISTS, () -> transactionService.create(dto));

            verifyNoInteractions(transactionRepository, transactionOutboxEventsService, transactionSchedulerService);
        }
    }

    @Nested
    @DisplayName("Cenários do update")
    class UpdateTests {

        @Test
        @DisplayName("Deve lançar erro ao atualizar transação feita com cartão")
        void shouldThrowWhenTransactionHasCreditCard() {
            Transaction transaction = TransactionTestDataBuilder.cardTransactionEntity(
                    userId, UUID.randomUUID(), UUID.randomUUID()
            );

            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);

            assertDomainError(TransactionErrorCode.CARD_TRANSACTIONS_CANNOT_BE_CHANGED,
                    () -> transactionService.update(transaction.getId(), TransactionTestDataBuilder.updateDTO()));

            verifyNoInteractions(transactionRepository, transactionOutboxEventsService, transactionSchedulerService);
        }

        @Test
        @DisplayName("Deve publicar o evento de atualização com os valores antigos")
        void shouldPublishUpdatedEventWithOldValues() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);

            UUID oldAccountId = transaction.getAccountId();
            BigDecimal oldAmount = transaction.getAmount();
            UUID newAccountId = UUID.randomUUID();

            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    newAccountId, null, null, new BigDecimal("200.00"), null, null
            );

            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubAccountBalance(oldAccountId);
            stubAccountBalance(newAccountId);

            doAnswer(invocation -> {
                transaction.setAccountId(newAccountId);
                transaction.setAmount(new BigDecimal("200.00"));
                return null;
            }).when(transactionMapper).updateEntityFromDTO(dto, transaction);

            when(transactionRepository.saveAndFlush(transaction)).thenReturn(transaction);

            transactionService.update(transaction.getId(), dto);

            verify(accountOwnershipValidator, times(1)).validate(newAccountId);
            verify(transactionOutboxEventsService, times(1)).publishTransactionUpdatedEventIfPaid(
                    transaction, oldAccountId, oldAmount, TypeTransactionEnum.EXPENSE, StatusTransactionEnum.PAID
            );
        }

        @Test
        @DisplayName("Deve reagendar quando continuar agendada e PENDING")
        void shouldRescheduleWhenStillScheduledAndPending() {
            Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(
                    userId, LocalDateTime.now().plusDays(1)
            );

            LocalDateTime newDate = LocalDateTime.now().plusDays(5);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(null, null, null, null, newDate, null);

            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubAccountBalance(transaction.getAccountId());

            doAnswer(invocation -> {
                transaction.setDate(newDate);
                return null;
            }).when(transactionMapper).updateEntityFromDTO(dto, transaction);
            when(transactionRepository.saveAndFlush(transaction)).thenReturn(transaction);

            transactionService.update(transaction.getId(), dto);

            verify(transactionSchedulerService, times(1)).schedule(transaction.getId(), newDate);
            verify(transactionSchedulerService, never()).cancel(any());
        }

        @Test
        @DisplayName("Não deve salvar quando a validação falhar")
        void shouldNotSaveWhenValidationFails() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);

            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, null, null, LocalDateTime.now().plusDays(1), null
            );

            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubAccountBalance(transaction.getAccountId());

            assertDomainError(TransactionErrorCode.UNSCHEDULED_TRANSACTION_DATE_NOT_ALLOWED,
                    () -> transactionService.update(transaction.getId(), dto));

            verifyNoInteractions(transactionMapper, transactionRepository, transactionOutboxEventsService, transactionOutbox);
        }

        @Test
        @DisplayName("Deve lançar erro ao atualizar uma transação FAILED")
        void shouldRefuseUpdatingAFailedTransaction() {
            Transaction transaction = TransactionTestDataBuilder.failedTransactionEntity(userId, LocalDateTime.now());

            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null
            );

            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubAccountBalance(transaction.getAccountId());

            assertDomainError(TransactionErrorCode.FAILED_TRANSACTION_CANNOT_BE_CHANGED,
                    () -> transactionService.update(transaction.getId(), dto));

            verifyNoInteractions(transactionMapper, transactionRepository, transactionOutboxEventsService, transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários do pay")
    class PayTests {

        private Transaction pending() {
            Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(
                    userId, LocalDateTime.now().plusDays(10));
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            return transaction;
        }

        @Test
        @DisplayName("Deve pagar com a data de agora, deixar processando, tirar o agendamento e publicar os avisos")
        void shouldPayAPendingTransactionNow() {
            Transaction transaction = pending();
            stubAccountBalance(transaction.getAccountId());
            when(transactionRepository.saveAndFlush(transaction)).thenReturn(transaction);
            LocalDateTime before = LocalDateTime.now();

            transactionService.pay(transaction.getId());

            assertEquals(StatusTransactionEnum.PROCESSING, transaction.getStatus());
            assertFalse(transaction.isScheduled());
            assertFalse(transaction.getDate().isBefore(before));
            assertFalse(transaction.getDate().isAfter(LocalDateTime.now()));
            verify(transactionSchedulerService).cancelAfterCommit(transaction.getId());
            verify(transactionOutbox).transactionChanged(transaction);
            verify(transactionOutboxEventsService).publishTransactionCreatedEventIfProcessing(transaction);
        }

        @Test
        @DisplayName("Sem saldo, deve continuar pendente e agendada")
        void shouldKeepTheScheduleWhenThereIsNoBalance() {
            Transaction transaction = pending();
            LocalDateTime scheduledDate = transaction.getDate();
            transaction.setAmount(new BigDecimal("5000.00"));
            stubAccountBalance(transaction.getAccountId());

            assertDomainError(TransactionErrorCode.INSUFFICIENT_BALANCE,
                    () -> transactionService.pay(transaction.getId()));

            assertEquals(StatusTransactionEnum.PENDING, transaction.getStatus());
            assertTrue(transaction.isScheduled());
            assertEquals(scheduledDate, transaction.getDate());
            verifyNoInteractions(transactionRepository, transactionSchedulerService,
                    transactionOutbox, transactionOutboxEventsService);
        }

        @Test
        @DisplayName("Não deve pagar duas vezes a mesma transação")
        void shouldNotPayTwice() {
            Transaction transaction = pending();
            transaction.setStatus(StatusTransactionEnum.PAID);

            assertDomainError(TransactionErrorCode.INVALID_PAYMENT_TRANSACTION_STATUS,
                    () -> transactionService.pay(transaction.getId()));

            verifyNoInteractions(transactionRepository, transactionSchedulerService,
                    transactionOutbox, transactionOutboxEventsService);
        }

        @Test
        @DisplayName("Deve propagar TransactionNotFound quando a transação não for do usuário")
        void shouldPropagateNotFound() {
            UUID id = UUID.randomUUID();
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(id)).thenThrow(new TransactionNotFound());

            assertThrows(TransactionNotFound.class, () -> transactionService.pay(id));

            verifyNoInteractions(transactionRepository, transactionSchedulerService,
                    transactionOutbox, transactionOutboxEventsService);
        }
    }

    @Nested
    @DisplayName("Cenários do delete")
    class DeleteTests {

        @Test
        @DisplayName("Deve excluir a transação e publicar o evento de exclusão")
        void shouldDeleteAndPublishEvent() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubAccountBalance(transaction.getAccountId());

            transactionService.delete(transaction.getId());

            verify(transactionRepository, times(1)).delete(transaction);
            verify(transactionOutbox, times(1)).transactionDeleted(transaction);
            verify(transactionOutboxEventsService, times(1)).publishTransactionDeletedEventIfPaid(transaction);
        }

        @Test
        @DisplayName("Não deve excluir uma compra de fatura já paga")
        void shouldNotDeleteAPaidCardPurchase() {
            Transaction transaction = TransactionTestDataBuilder.cardTransactionEntity(
                    userId, UUID.randomUUID(), UUID.randomUUID());

            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubAccountBalance(transaction.getAccountId());
            when(creditCardClient.isPurchaseAlreadyPaid(transaction.getId())).thenReturn(true);

            assertDomainError(TransactionErrorCode.CARD_PURCHASE_ALREADY_PAID,
                    () -> transactionService.delete(transaction.getId()));

            verifyNoInteractions(transactionRepository, transactionOutboxEventsService, transactionOutbox);
        }

        @Test
        @DisplayName("Deve propagar TransactionNotFound e não excluir quando a transação não existir")
        void shouldPropagateNotFound() {
            UUID id = UUID.randomUUID();
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(id)).thenThrow(new TransactionNotFound());

            assertThrows(TransactionNotFound.class, () -> transactionService.delete(id));

            verifyNoInteractions(transactionRepository, transactionOutboxEventsService, transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários do restore")
    class RestoreTests {

        @Test
        @DisplayName("Deve restaurar a transação excluída e publicar o evento de restauração")
        void shouldRestoreAndPublishEvent() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId, true);
            when(transactionSelector.getTransactionByIdAndUserIncludingDeletedForUpdate(transaction.getId())).thenReturn(transaction);

            stubAccountBalance(transaction.getAccountId());

            transactionService.restore(transaction.getId());

            assertFalse(transaction.isDeleted());
            verify(transactionRepository, times(1)).saveAndFlush(transaction);
            verify(transactionOutbox, times(1)).transactionChanged(transaction);
            verify(transactionOutboxEventsService, times(1)).publishTransactionRestoreEventIfPaid(transaction);
        }

        @Test
        @DisplayName("Não deve restaurar uma transação que não está excluída")
        void shouldNotRestoreWhenNotDeleted() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId, false);
            when(transactionSelector.getTransactionByIdAndUserIncludingDeletedForUpdate(transaction.getId())).thenReturn(transaction);

            assertDomainError(TransactionErrorCode.RESTORE_TRANSACTION_NOT_DELETED,
                    () -> transactionService.restore(transaction.getId()));

            verifyNoInteractions(transactionRepository, transactionOutboxEventsService, transactionOutbox);
        }

        @Test
        @DisplayName("Não deve restaurar quando o limite do cartão for insuficiente")
        void shouldNotRestoreWhenCardLimitIsInsufficient() {
            UUID accountId = UUID.randomUUID();
            UUID cardId = UUID.randomUUID();

            Transaction transaction = TransactionTestDataBuilder.cardTransactionEntity(userId, accountId, cardId);
            transaction.setDeleted(true);
            stubAccountBalance(accountId);

            when(transactionSelector.getTransactionByIdAndUserIncludingDeletedForUpdate(transaction.getId())).thenReturn(transaction);
            when(creditCardClient.getCreditCardInternalSummary(cardId)).thenReturn(
                    TransactionTestDataBuilder.creditCardInternalSummaryDTO(cardId, accountId, new BigDecimal("10.00"))
            );

            assertDomainError(TransactionErrorCode.INSUFFICIENT_LIMIT_ON_THE_CARD,
                    () -> transactionService.restore(transaction.getId()));

            assertTrue(transaction.isDeleted());
            verifyNoInteractions(transactionRepository, transactionOutboxEventsService, transactionOutbox);
        }
    }

    @Nested
    @DisplayName("Cenários de conta excluída")
    class DeletedAccountTests {

        private void stubDeletedAccount(Transaction transaction) {
            when(accountClient.getAccountSummaryInternal(transaction.getAccountId())).thenReturn(
                    TransactionTestDataBuilder.deletedAccountSummaryInternalDTO(transaction.getAccountId()));
        }

        private void assertRefusedWithoutWriting(org.junit.jupiter.api.function.Executable operation) {
            assertDomainError(TransactionErrorCode.DELETED_ACCOUNT_TRANSACTION, operation);
            verifyNoInteractions(transactionMapper, transactionRepository, transactionSchedulerService,
                    transactionOutbox, transactionOutboxEventsService);
        }

        @Test
        @DisplayName("Não deve gravar nada ao alterar uma transação de conta excluída")
        void shouldNotUpdate() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubDeletedAccount(transaction);
            UpdateTransactionDTO dto = TransactionTestDataBuilder.updateDTO(
                    null, null, "Nova descrição", null, null, null);

            assertRefusedWithoutWriting(() -> transactionService.update(transaction.getId(), dto));
        }

        @Test
        @DisplayName("Não deve gravar nada ao excluir uma transação de conta excluída")
        void shouldNotDelete() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId);
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubDeletedAccount(transaction);

            assertRefusedWithoutWriting(() -> transactionService.delete(transaction.getId()));
        }

        @Test
        @DisplayName("Deve manter excluída a transação de uma conta excluída ao tentar restaurar")
        void shouldNotRestore() {
            Transaction transaction = TransactionTestDataBuilder.transactionEntity(userId, true);
            when(transactionSelector.getTransactionByIdAndUserIncludingDeletedForUpdate(transaction.getId()))
                    .thenReturn(transaction);
            stubDeletedAccount(transaction);

            assertRefusedWithoutWriting(() -> transactionService.restore(transaction.getId()));

            assertTrue(transaction.isDeleted());
        }

        @Test
        @DisplayName("Deve manter pendente e agendada a transação de uma conta excluída ao tentar pagar")
        void shouldNotPay() {
            Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(
                    userId, LocalDateTime.now().plusDays(10));
            when(transactionSelector.getTransactionByUserIdAndIdForUpdate(transaction.getId())).thenReturn(transaction);
            stubDeletedAccount(transaction);

            assertRefusedWithoutWriting(() -> transactionService.pay(transaction.getId()));

            assertEquals(StatusTransactionEnum.PENDING, transaction.getStatus());
            assertTrue(transaction.isScheduled());
        }
    }
}
