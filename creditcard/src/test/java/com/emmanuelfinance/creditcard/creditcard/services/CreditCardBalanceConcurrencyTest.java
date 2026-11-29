package com.emmanuelfinance.creditcard.creditcard.services;

import com.emmanuelfinance.creditcard.CreditCardTestDataBuilder;
import com.emmanuelfinance.creditcard.creditcard.CreditCard;
import com.emmanuelfinance.creditcard.creditcard.CreditCardRepository;
import com.emmanuelfinance.creditcard.creditcard.CreditCardSelector;
import com.emmanuelfinance.creditcard.creditcard.exceptions.CreditCardDomainException;
import com.emmanuelfinance.creditcard.creditcard.utils.CreditCardBalanceKafkaUtils;
import com.emmanuelfinance.creditcard.invoice.InvoiceTestDataBuilder;
import com.emmanuelfinance.creditcard.invoice.services.InvoiceService;
import com.emmanuelfinance.creditcard.outbox.OutboxService;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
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
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:card-lock;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({CreditCardBalanceKafkaService.class, CreditCardBalanceKafkaUtils.class, CreditCardSelector.class})
// sem a transação do teste, cada compra abre e confirma a própria, como em produção
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CreditCardBalanceConcurrencyTest {

    @Autowired
    private CreditCardBalanceKafkaService creditCardBalanceKafkaService;

    @Autowired
    private CreditCardRepository creditCardRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockBean
    private InvoiceService invoiceService;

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
        jdbcTemplate.update("DELETE FROM credit_card");
    }

    private CreditCard cardWithLimit(String availableLimit) {
        CreditCard card = CreditCardTestDataBuilder.createEntity(
                CreditCardTestDataBuilder.createCardDTO(), UUID.randomUUID(), false);
        card.setId(null);
        card.setVersion(null);
        card.setAvailableLimit(new BigDecimal(availableLimit));
        return creditCardRepository.saveAndFlush(card);
    }

    private TransactionCreatedEvent purchase(UUID cardId, String amount) {
        return InvoiceTestDataBuilder.transactionCreatedEvent(
                UUID.randomUUID(), cardId, new BigDecimal(amount), 1, LocalDateTime.now());
    }

    @Test
    @DisplayName("A segunda compra simultânea deve esperar a primeira e ser recusada")
    void shouldMakeTheSecondPurchaseWaitAndRefuseIt() throws Exception {
        when(processedEventService.register(any())).thenReturn(true);
        UUID cardId = cardWithLimit("100.00").getId();
        CountDownLatch firstApplied = new CountDownLatch(1);
        CountDownLatch finishFirst = new CountDownLatch(1);

        // a primeira desconta e fica com a transação aberta
        Future<?> first = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
            creditCardBalanceKafkaService.processTransactionCreate(purchase(cardId, "80.00"));
            firstApplied.countDown();
            await(finishFirst);
        }));
        assertTrue(firstApplied.await(5, TimeUnit.SECONDS));

        Future<?> second = executor.submit(
                () -> creditCardBalanceKafkaService.processTransactionCreate(purchase(cardId, "80.00")));

        // enquanto a primeira não termina, a segunda fica parada na trava
        assertThrows(TimeoutException.class, () -> second.get(500, TimeUnit.MILLISECONDS));

        finishFirst.countDown();
        first.get(5, TimeUnit.SECONDS);
        ExecutionException refused = assertThrows(ExecutionException.class, () -> second.get(5, TimeUnit.SECONDS));

        assertInstanceOf(CreditCardDomainException.class, refused.getCause());
        assertEquals(new BigDecimal("20.00"),
                creditCardRepository.findById(cardId).orElseThrow().getAvailableLimit());
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
