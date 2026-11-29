package com.emmanuelfinance.account.services;

import com.emmanuelfinance.account.Account;
import com.emmanuelfinance.account.AccountRepository;
import com.emmanuelfinance.account.AccountSelector;
import com.emmanuelfinance.account.AccountTestDataBuilder;
import com.emmanuelfinance.account.exceptions.AccountDomainException;
import com.emmanuelfinance.account.outbox.OutboxService;
import com.emmanuelfinance.account.utils.AccountBalanceUtils;
import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.security.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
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
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// usa um banco de verdade, com um tempo de espera pela trava maior que o do teste
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:account-lock;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({AccountBalanceService.class, AccountBalanceUtils.class, AccountSelector.class})
// sem a transação do teste, cada movimentação abre e confirma a própria, como em produção
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AccountBalanceConcurrencyTest {

    @Autowired
    private AccountBalanceService accountBalanceService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockBean
    private ProcessedEventService processedEventService;

    @MockBean
    private OutboxService outboxService;

    @MockBean
    private SecurityUtils securityUtils;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        jdbcTemplate.update("DELETE FROM account");
    }

    private Account accountWithBalance(String balance) {
        Account account = AccountTestDataBuilder.accountEntity(
                AccountTestDataBuilder.createAccountDTO(), UUID.randomUUID(), false);
        account.setId(null);
        account.setVersion(null);
        account.setCurrentBalance(new BigDecimal(balance));
        return accountRepository.saveAndFlush(account);
    }

    private TransactionCreatedEvent expense(UUID accountId, String amount) {
        return new TransactionCreatedEvent(UUID.randomUUID(), accountId, null, UUID.randomUUID(),
                new BigDecimal(amount), 1, TypeTransactionEnum.EXPENSE, StatusTransactionEnum.PAID,
                LocalDateTime.now(), UUID.randomUUID());
    }

    @Test
    @DisplayName("A segunda despesa simultânea deve esperar a primeira e ser recusada")
    void shouldMakeTheSecondExpenseWaitAndRefuseIt() throws Exception {
        when(processedEventService.register(any())).thenReturn(true);
        UUID accountId = accountWithBalance("100.00").getId();
        CountDownLatch firstApplied = new CountDownLatch(1);
        CountDownLatch finishFirst = new CountDownLatch(1);

        // a primeira desconta e fica com a transação aberta
        Future<?> first = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
            accountBalanceService.updateBalanceFromTransaction(expense(accountId, "80.00"));
            firstApplied.countDown();
            await(finishFirst);
        }));
        assertTrue(firstApplied.await(5, TimeUnit.SECONDS));

        Future<?> second = executor.submit(
                () -> accountBalanceService.updateBalanceFromTransaction(expense(accountId, "80.00")));

        // enquanto a primeira não termina, a segunda fica parada na trava
        assertThrows(TimeoutException.class, () -> second.get(500, TimeUnit.MILLISECONDS));

        finishFirst.countDown();
        first.get(5, TimeUnit.SECONDS);
        ExecutionException refused = assertThrows(ExecutionException.class, () -> second.get(5, TimeUnit.SECONDS));

        assertInstanceOf(AccountDomainException.class, refused.getCause());
        assertEquals(new BigDecimal("20.00"), accountRepository.findById(accountId).orElseThrow().getCurrentBalance());
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
