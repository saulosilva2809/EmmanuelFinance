package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.TransactionTestDataBuilder;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionDomainException;
import com.emmanuelfinance.transaction.transaction.exceptions.TransactionErrorCode;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import com.emmanuelfinance.transaction.transaction.services.scheduler.TransactionSchedulerService;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidator;
import com.emmanuelfinance.transaction.transaction.validators.TransactionValidatorUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.when;

// usa um banco de verdade, com um tempo de espera pela trava maior que o do teste (EF-85)
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:transaction-lock;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({TransactionService.class, TransactionSelector.class, TransactionValidator.class})
// sem a transação do teste, cada operação abre e confirma a própria, como em produção
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("TransactionService (operações ao mesmo tempo)")
class TransactionServiceConcurrencyTest {

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockBean
    private SecurityUtils securityUtils;

    // as regras de verdade são testadas à parte; aqui o que importa é o estado que cada regra recebe
    @MockBean
    private TransactionValidatorUtils utils;

    @MockBean
    private TransactionMapper transactionMapper;

    @MockBean
    private IdempotencyService idempotencyService;

    @MockBean
    private TransactionOutboxEventsService transactionOutboxEventsService;

    @MockBean
    private TransactionSchedulerService transactionSchedulerService;

    @MockBean
    private TransactionOutbox transactionOutbox;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(securityUtils.getCurrentUserId()).thenReturn(userId);
        doCallRealMethod().when(utils).checkIfIsNotProcessing(any());
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        jdbcTemplate.update("DELETE FROM transaction");
    }

    private UUID savedPendingTransaction() {
        Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(
                userId, LocalDateTime.now().plusDays(1));
        transaction.setId(null);
        return transactionRepository.saveAndFlush(transaction).getId();
    }

    // mantém a transação aberta (com a linha travada) até o teste mandar soltar
    private Future<?> holdOpen(Runnable operation, CountDownLatch operationDone, CountDownLatch release) {
        return executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
            operation.run();
            operationDone.countDown();
            await(release);
        }));
    }

    private void assertWaitsUntilReleased(Future<?> operation, CountDownLatch release, Future<?> holder)
            throws Exception {
        // enquanto o outro não termina, a operação fica parada na trava
        assertThrows(TimeoutException.class, () -> operation.get(500, TimeUnit.MILLISECONDS));

        release.countDown();
        holder.get(5, TimeUnit.SECONDS);
        operation.get(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("Deve esperar o pagamento terminar antes de excluir, e recusar porque ficou processando")
    void shouldMakeTheDeletionWaitForThePaymentAndRefuseIt() throws Exception {
        UUID id = savedPendingTransaction();
        CountDownLatch paid = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> payment = holdOpen(() -> transactionService.pay(id), paid, release);
        assertTrue(paid.await(5, TimeUnit.SECONDS));
        Future<?> deletion = executor.submit(() -> transactionService.delete(id));

        // se não esperasse, a exclusão leria a transação ainda pendente e passaria
        assertWaitsAndIsRefusedForProcessing(deletion, release, payment);
    }

    @Test
    @DisplayName("Deve esperar o pagamento terminar antes de alterar, e recusar porque ficou processando")
    void shouldMakeTheUpdateWaitForThePaymentAndRefuseIt() throws Exception {
        UUID id = savedPendingTransaction();
        CountDownLatch paid = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> payment = holdOpen(() -> transactionService.pay(id), paid, release);
        assertTrue(paid.await(5, TimeUnit.SECONDS));
        Future<?> update = executor.submit(() -> transactionService.update(id, TransactionTestDataBuilder.updateDTO()));

        assertWaitsAndIsRefusedForProcessing(update, release, payment);
    }

    @Test
    @DisplayName("Deve esperar a exclusão terminar antes de restaurar, e restaurar a transação já excluída")
    void shouldMakeTheRestoreWaitForTheDeletion() throws Exception {
        UUID id = savedPendingTransaction();
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        // a restauração desmarca a exclusão logo depois de validar, então o estado é guardado na hora da regra
        AtomicBoolean wasDeletedWhenValidated = new AtomicBoolean();
        doAnswer(invocation -> {
            wasDeletedWhenValidated.set(invocation.<Transaction>getArgument(0).isDeleted());
            return null;
        }).when(utils).checkIfTransactionIsDeleted(any());

        Future<?> deletion = holdOpen(() -> transactionService.delete(id), deleted, release);
        assertTrue(deleted.await(5, TimeUnit.SECONDS));
        Future<?> restore = executor.submit(() -> transactionService.restore(id));

        assertWaitsUntilReleased(restore, release, deletion);

        // se não esperasse, a restauração leria a transação ainda ativa
        assertTrue(wasDeletedWhenValidated.get());
    }

    private void assertWaitsAndIsRefusedForProcessing(Future<?> operation, CountDownLatch release, Future<?> holder)
            throws Exception {
        assertThrows(TimeoutException.class, () -> operation.get(500, TimeUnit.MILLISECONDS));

        release.countDown();
        holder.get(5, TimeUnit.SECONDS);
        ExecutionException refused = assertThrows(ExecutionException.class, () -> operation.get(5, TimeUnit.SECONDS));

        TransactionDomainException cause = assertInstanceOf(TransactionDomainException.class, refused.getCause());
        assertEquals(TransactionErrorCode.TRANSACTION_STILL_PROCESSING.getMessage(), cause.getMessage());
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
