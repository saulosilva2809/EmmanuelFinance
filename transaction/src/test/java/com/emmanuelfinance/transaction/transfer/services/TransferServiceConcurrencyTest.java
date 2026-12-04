package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.shared.enums.BanksEnum;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.dto.AccountSummaryInternalDTO;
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
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// usa um banco de verdade, com um tempo de espera pela trava maior que o do teste (EF-90)
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:transfer-service-lock;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({TransferService.class, TransferSelector.class, TransferValidatorService.class})
// sem a transação do teste, cada operação abre e confirma a própria, como em produção
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("TransferService (operações ao mesmo tempo)")
class TransferServiceConcurrencyTest {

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
    private IdempotencyService idempotencyService;

    @MockBean
    private TransferMapper transferMapper;

    @MockBean
    private TransferEventsService transferEventsService;

    @MockBean
    private TransferOutbox transferOutbox;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final UUID userId = UUID.randomUUID();
    private final UpdateTransferDTO newAmount = new UpdateTransferDTO(null, null, new BigDecimal("150.00"), null);

    @BeforeEach
    void setUp() {
        when(securityUtils.getCurrentUserId()).thenReturn(userId);
        // saldo de sobra, para só a trava e o estado da transferência decidirem
        when(accountClient.getAccountSummaryInternal(any())).thenReturn(new AccountSummaryInternalDTO(
                UUID.randomUUID(), "Conta", BanksEnum.C6_BANK, new BigDecimal("1000.00"), false));
        doAnswer(invocation -> {
            Transfer transfer = invocation.getArgument(1);
            transfer.setAmount(newAmount.amount());
            return null;
        }).when(transferMapper).updateEntityFromDTO(any(), any());
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        jdbcTemplate.update("DELETE FROM transfer");
    }

    private UUID savedPaidTransfer() {
        Transfer transfer = TransferTestDataBuilder.paidTransfer();
        transfer.setId(null);
        transfer.setUserId(userId);
        return transferRepository.saveAndFlush(transfer).getId();
    }

    private Transfer reload(UUID id) {
        return transferRepository.findById(id).orElseThrow();
    }

    @Test
    @DisplayName("Deve aceitar só uma de duas exclusões ao mesmo tempo, com um único aviso")
    void shouldAcceptOnlyOneOfTwoSimultaneousDeletions() throws Exception {
        UUID id = savedPaidTransfer();

        assertSecondWaitsAndIsRefused(() -> transferService.delete(id), () -> transferService.delete(id),
                TransferErrorCode.TRANSFER_NOT_FOUND);

        assertTrue(reload(id).isDeleted());
        verify(transferEventsService, times(1)).publishDeletedIfPaid(any());
    }

    @Test
    @DisplayName("Deve recusar a alteração que esperou a exclusão da mesma transferência")
    void shouldRefuseAnUpdateThatWaitedForADeletion() throws Exception {
        UUID id = savedPaidTransfer();

        assertSecondWaitsAndIsRefused(() -> transferService.delete(id), () -> transferService.update(id, newAmount),
                TransferErrorCode.TRANSFER_NOT_FOUND);

        assertEquals(0, new BigDecimal("100.00").compareTo(reload(id).getAmount()));
    }

    @Test
    @DisplayName("Deve excluir com o valor novo quando a exclusão esperou uma alteração")
    void shouldDeleteWithTheNewAmountAfterWaitingForAnUpdate() throws Exception {
        UUID id = savedPaidTransfer();
        CountDownLatch updated = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> update = holdOpen(() -> transferService.update(id, newAmount), updated, release);
        assertTrue(updated.await(5, TimeUnit.SECONDS));
        Future<?> deletion = executor.submit(() -> transferService.delete(id));

        assertThrows(TimeoutException.class, () -> deletion.get(500, TimeUnit.MILLISECONDS));
        release.countDown();
        update.get(5, TimeUnit.SECONDS);
        deletion.get(5, TimeUnit.SECONDS);

        // o aviso da exclusão precisa devolver o valor que está valendo, e não o de antes da alteração
        ArgumentCaptor<Transfer> deleted = ArgumentCaptor.forClass(Transfer.class);
        verify(transferEventsService).publishDeletedIfPaid(deleted.capture());
        assertEquals(0, newAmount.amount().compareTo(deleted.getValue().getAmount()));
    }

    @Test
    @DisplayName("Deve aceitar só uma de duas restaurações ao mesmo tempo, com um único aviso")
    void shouldAcceptOnlyOneOfTwoSimultaneousRestores() throws Exception {
        UUID id = savedPaidTransfer();
        transferService.delete(id);

        assertSecondWaitsAndIsRefused(() -> transferService.restore(id), () -> transferService.restore(id),
                TransferErrorCode.RESTORE_TRANSFER_NOT_DELETED);

        verify(transferEventsService, times(1)).publishRestoredIfPaid(any());
    }

    @Test
    @DisplayName("Não deve alterar, excluir nem restaurar a transferência de outra pessoa")
    void shouldNotFindAnotherUsersTransfer() {
        UUID id = savedPaidTransfer();
        when(securityUtils.getCurrentUserId()).thenReturn(UUID.randomUUID());

        assertError(TransferErrorCode.TRANSFER_NOT_FOUND, () -> transferService.update(id, newAmount));
        assertError(TransferErrorCode.TRANSFER_NOT_FOUND, () -> transferService.delete(id));
        assertError(TransferErrorCode.TRANSFER_NOT_FOUND, () -> transferService.restore(id));
    }

    private void assertError(TransferErrorCode expected, Runnable operation) {
        TransferDomainException exception = assertThrows(TransferDomainException.class, operation::run);
        assertEquals(expected.getMessage(), exception.getMessage());
    }

    // a primeira fica aberta com a linha travada; a segunda precisa esperar e, ao ler o estado novo, ser recusada
    private void assertSecondWaitsAndIsRefused(Runnable first, Runnable second, TransferErrorCode expected)
            throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<?> holder = holdOpen(first, done, release);
        assertTrue(done.await(5, TimeUnit.SECONDS));
        Future<?> waiting = executor.submit(second);

        assertThrows(TimeoutException.class, () -> waiting.get(500, TimeUnit.MILLISECONDS));
        release.countDown();
        holder.get(5, TimeUnit.SECONDS);

        ExecutionException failure = assertThrows(ExecutionException.class, () -> waiting.get(5, TimeUnit.SECONDS));
        assertInstanceOf(TransferDomainException.class, failure.getCause());
        assertEquals(expected.getMessage(), failure.getCause().getMessage());
    }

    // mantém a transação do banco aberta (com a linha travada) até o teste mandar soltar
    private Future<?> holdOpen(Runnable operation, CountDownLatch operationDone, CountDownLatch release) {
        return executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
            operation.run();
            operationDone.countDown();
            await(release);
        }));
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
