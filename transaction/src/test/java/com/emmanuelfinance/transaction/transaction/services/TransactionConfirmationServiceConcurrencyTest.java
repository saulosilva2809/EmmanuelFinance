package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.enums.FailedOperationEnum;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionFailedEvent;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// usa um banco de verdade, com um tempo de espera pela trava maior que o do teste (EF-76)
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:transaction-confirmation-lock;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({TransactionConfirmationService.class, TransactionFailureService.class, TransactionService.class,
        TransactionSelector.class, TransactionValidator.class})
// sem a transação do teste, cada operação abre e confirma a própria, como em produção
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("TransactionConfirmationService (operações ao mesmo tempo)")
class TransactionConfirmationServiceConcurrencyTest {

    @Autowired
    private TransactionConfirmationService transactionConfirmationService;

    @Autowired
    private TransactionFailureService transactionFailureService;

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

    // só a regra do processando é a de verdade; as outras são testadas à parte
    @MockBean
    private TransactionValidatorUtils utils;

    @MockBean
    private ProcessedEventService processedEventService;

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

    private UUID savedProcessingTransaction() {
        Transaction transaction = TransactionTestDataBuilder.pendingTransactionEntity(userId, LocalDateTime.now());
        transaction.setId(null);
        transaction.setStatus(StatusTransactionEnum.PROCESSING);
        return transactionRepository.saveAndFlush(transaction).getId();
    }

    private TransactionConfirmedEvent confirmationOf(UUID id) {
        return new TransactionConfirmedEvent(id, UUID.randomUUID());
    }

    private Transaction reload(UUID id) {
        return transactionRepository.findById(id).orElseThrow();
    }

    @Test
    @DisplayName("Deve recusar excluir e alterar enquanto a transação está processando, sem mudar nada")
    void shouldRefuseChangesWhileProcessing() {
        UUID id = savedProcessingTransaction();

        TransactionDomainException deletion = assertThrows(TransactionDomainException.class,
                () -> transactionService.delete(id));
        TransactionDomainException update = assertThrows(TransactionDomainException.class,
                () -> transactionService.update(id, TransactionTestDataBuilder.updateDTO()));

        assertEquals(TransactionErrorCode.TRANSACTION_STILL_PROCESSING.getMessage(), deletion.getMessage());
        assertEquals(TransactionErrorCode.TRANSACTION_STILL_PROCESSING.getMessage(), update.getMessage());
        assertEquals(StatusTransactionEnum.PROCESSING, reload(id).getStatus());
    }

    @Test
    @DisplayName("Deve fazer a exclusão esperar a confirmação terminar, e excluir a transação já paga")
    void shouldMakeTheDeletionWaitForTheConfirmation() throws Exception {
        UUID id = savedProcessingTransaction();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> confirmation = holdOpen(
                () -> transactionConfirmationService.confirm(confirmationOf(id)), confirmed, release);
        assertTrue(confirmed.await(5, TimeUnit.SECONDS));
        Future<?> deletion = executor.submit(() -> transactionService.delete(id));

        // se não esperasse, leria ainda processando e seria recusada
        assertWaitsUntilReleased(deletion, release, confirmation);

        assertTrue(reload(id).isDeleted());
    }

    @Test
    @DisplayName("Deve fazer a alteração esperar a confirmação terminar, e alterar a transação já paga")
    void shouldMakeTheUpdateWaitForTheConfirmation() throws Exception {
        UUID id = savedProcessingTransaction();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> confirmation = holdOpen(
                () -> transactionConfirmationService.confirm(confirmationOf(id)), confirmed, release);
        assertTrue(confirmed.await(5, TimeUnit.SECONDS));
        Future<?> update = executor.submit(() -> transactionService.update(id, TransactionTestDataBuilder.updateDTO()));

        assertWaitsUntilReleased(update, release, confirmation);

        assertEquals(StatusTransactionEnum.PAID, reload(id).getStatus());
    }

    @Test
    @DisplayName("Deve gravar uma vez só quando duas confirmações chegam ao mesmo tempo")
    void shouldApplyOnlyOneOfTwoSimultaneousConfirmations() throws Exception {
        UUID id = savedProcessingTransaction();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> first = holdOpen(
                () -> transactionConfirmationService.confirm(confirmationOf(id)), confirmed, release);
        assertTrue(confirmed.await(5, TimeUnit.SECONDS));
        Future<?> second = executor.submit(() -> transactionConfirmationService.confirm(confirmationOf(id)));

        assertWaitsUntilReleased(second, release, first);

        verify(transactionOutbox, times(1)).transactionChanged(any());
    }

    @Test
    @DisplayName("Deve ignorar a confirmação que esperou uma falha da mesma transação")
    void shouldIgnoreAConfirmationThatWaitedForAFailure() throws Exception {
        UUID id = savedProcessingTransaction();
        CountDownLatch failed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TransactionFailedEvent failure = new TransactionFailedEvent(id, FailedOperationEnum.CREATE, null, null, null, null);

        Future<?> compensation = holdOpen(() -> transactionFailureService.compensate(failure), failed, release);
        assertTrue(failed.await(5, TimeUnit.SECONDS));
        Future<?> confirmation = executor.submit(() -> transactionConfirmationService.confirm(confirmationOf(id)));

        assertWaitsUntilReleased(confirmation, release, compensation);

        assertEquals(StatusTransactionEnum.FAILED, reload(id).getStatus());
    }

    @Test
    @DisplayName("Não deve deixar a linha travada depois de recusar, para a confirmação seguir")
    void shouldNotLeaveTheRowLockedAfterRefusing() throws Exception {
        UUID id = savedProcessingTransaction();

        Future<?> refused = executor.submit(() -> transactionService.delete(id));
        ExecutionException exception = assertThrows(ExecutionException.class, () -> refused.get(5, TimeUnit.SECONDS));
        // a recusa desfaz a transação do banco e solta a trava, então a confirmação não fica presa
        Future<?> confirmation = executor.submit(() -> transactionConfirmationService.confirm(confirmationOf(id)));
        confirmation.get(5, TimeUnit.SECONDS);

        assertInstanceOf(TransactionDomainException.class, exception.getCause());
        assertEquals(StatusTransactionEnum.PAID, reload(id).getStatus());
    }

    // mantém a transação do banco aberta (com a linha travada) até o teste mandar soltar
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

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
