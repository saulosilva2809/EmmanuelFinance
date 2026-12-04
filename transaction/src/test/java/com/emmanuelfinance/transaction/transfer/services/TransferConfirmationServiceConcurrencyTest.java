package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.shared.enums.BanksEnum;
import com.emmanuelfinance.shared.enums.FailedOperationEnum;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.dto.AccountSummaryInternalDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferConfirmedEvent;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferFailedEvent;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transaction.services.IdempotencyService;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferMapper;
import com.emmanuelfinance.transaction.transfer.TransferRepository;
import com.emmanuelfinance.transaction.transfer.TransferSelector;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import com.emmanuelfinance.transaction.transfer.dtos.UpdateTransferDTO;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferDomainException;
import com.emmanuelfinance.transaction.transfer.exceptions.TransferErrorCode;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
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

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// usa um banco de verdade, com um tempo de espera pela trava maior que o do teste (EF-76)
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:transfer-confirmation-lock;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({TransferConfirmationService.class, TransferFailureService.class, TransferService.class,
        TransferSelector.class, TransferValidatorService.class})
// sem a transação do teste, cada operação abre e confirma a própria, como em produção
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("TransferConfirmationService (operações ao mesmo tempo)")
class TransferConfirmationServiceConcurrencyTest {

    @Autowired
    private TransferConfirmationService transferConfirmationService;

    @Autowired
    private TransferFailureService transferFailureService;

    @Autowired
    private TransferService transferService;

    @Autowired
    private TransferRepository transferRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockBean
    private SecurityUtils securityUtils;

    @MockBean
    private AccountOwnershipValidator accountOwnershipValidator;

    @MockBean
    private AccountClient accountClient;

    @MockBean
    private ProcessedEventService processedEventService;

    @MockBean
    private IdempotencyService idempotencyService;

    @MockBean
    private TransferMapper transferMapper;

    @MockBean
    private TransferEventsService transferEventsService;

    @MockBean
    private TransferOutbox transferOutbox;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(securityUtils.getCurrentUserId()).thenReturn(userId);
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        jdbcTemplate.update("DELETE FROM transfer");
    }

    private UUID savedProcessingTransfer() {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        transfer.setId(null);
        transfer.setUserId(userId);
        transfer.setStatus(StatusTransactionEnum.PROCESSING);
        return transferRepository.saveAndFlush(transfer).getId();
    }

    private TransferConfirmedEvent confirmationOf(UUID id) {
        return new TransferConfirmedEvent(id, UUID.randomUUID());
    }

    private Transfer reload(UUID id) {
        return transferRepository.findById(id).orElseThrow();
    }

    private void assertRefusedForProcessing(Runnable operation) {
        TransferDomainException exception = assertThrows(TransferDomainException.class, operation::run);
        assertEquals(TransferErrorCode.TRANSFER_STILL_PROCESSING.getMessage(), exception.getMessage());
    }

    @Test
    @DisplayName("Deve recusar excluir e alterar enquanto a transferência está processando, sem mudar nada")
    void shouldRefuseChangesWhileProcessing() {
        UUID id = savedProcessingTransfer();
        UpdateTransferDTO data = new UpdateTransferDTO(null, null, new BigDecimal("150.00"), null);

        assertRefusedForProcessing(() -> transferService.delete(id));
        assertRefusedForProcessing(() -> transferService.update(id, data));

        assertEquals(StatusTransactionEnum.PROCESSING, reload(id).getStatus());
    }

    @Test
    @DisplayName("Deve fazer a exclusão esperar a confirmação e então excluir a transferência já paga")
    void shouldMakeTheDeletionWaitForTheConfirmation() throws Exception {
        UUID id = savedProcessingTransfer();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // paga, a exclusão passa a conferir se o destino ainda tem o valor
        when(accountClient.getAccountSummaryInternal(any())).thenReturn(new AccountSummaryInternalDTO(
                UUID.randomUUID(), "Conta", BanksEnum.C6_BANK, new BigDecimal("1000.00"), false));

        Future<?> confirmation = holdOpen(
                () -> transferConfirmationService.confirm(confirmationOf(id)), confirmed, release);
        assertTrue(confirmed.await(5, TimeUnit.SECONDS));
        Future<?> deletion = executor.submit(() -> transferService.delete(id));

        // se a exclusão não esperasse, leria processando e seria recusada
        assertWaitsUntilReleased(deletion, release, confirmation);

        assertTrue(reload(id).isDeleted());
        verify(transferEventsService).publishDeletedIfPaid(any());
    }

    @Test
    @DisplayName("Deve gravar uma vez só quando duas confirmações chegam ao mesmo tempo")
    void shouldApplyOnlyOneOfTwoSimultaneousConfirmations() throws Exception {
        UUID id = savedProcessingTransfer();
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> first = holdOpen(
                () -> transferConfirmationService.confirm(confirmationOf(id)), confirmed, release);
        assertTrue(confirmed.await(5, TimeUnit.SECONDS));
        Future<?> second = executor.submit(() -> transferConfirmationService.confirm(confirmationOf(id)));

        assertWaitsUntilReleased(second, release, first);

        verify(transferOutbox, times(1)).transferChanged(any());
    }

    @Test
    @DisplayName("Deve ignorar a confirmação que esperou uma falha da mesma transferência")
    void shouldIgnoreAConfirmationThatWaitedForAFailure() throws Exception {
        UUID id = savedProcessingTransfer();
        CountDownLatch failed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TransferFailedEvent failure = new TransferFailedEvent(id, FailedOperationEnum.CREATE, null, null, null);

        Future<?> compensation = holdOpen(() -> transferFailureService.compensate(failure), failed, release);
        assertTrue(failed.await(5, TimeUnit.SECONDS));
        Future<?> confirmation = executor.submit(() -> transferConfirmationService.confirm(confirmationOf(id)));

        assertWaitsUntilReleased(confirmation, release, compensation);

        assertEquals(StatusTransactionEnum.FAILED, reload(id).getStatus());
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
