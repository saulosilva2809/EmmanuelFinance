package com.emmanuelfinance.creditcard.outbox;

import com.emmanuelfinance.creditcard.creditcard.kafka.CreditCardProducer;
import com.emmanuelfinance.creditcard.outbox.enums.CreditCardOutboxEventType;
import com.emmanuelfinance.creditcard.outbox.enums.TransactionOutboxEventType;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransactionOutboxDispatcher")
class TransactionOutboxDispatcherTest {

    @Mock
    private CreditCardProducer creditCardProducer;

    @Spy
    private ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @InjectMocks
    private TransactionOutboxDispatcher dispatcher;

    private final TransactionConfirmedEvent confirmed = new TransactionConfirmedEvent(UUID.randomUUID(), UUID.randomUUID());

    @Test
    @DisplayName("Deve atender só o tipo de transação confirmada")
    void shouldSupportOnlyTheTransactionConfirmedType() {
        assertTrue(dispatcher.supports(TransactionOutboxEventType.TRANSACTION_CONFIRMED));
        assertFalse(dispatcher.supports(CreditCardOutboxEventType.CREDIT_CARD_CHANGED));
    }

    @Test
    @DisplayName("Deve atender o tipo mesmo quando ele voltar do banco só como texto")
    void shouldSupportTheTypeReadBackAsText() {
        assertTrue(dispatcher.supports(() -> "TRANSACTION_CONFIRMED"));
    }

    @Test
    @DisplayName("Deve publicar a confirmação com os mesmos dados da linha")
    void shouldPublishTheConfirmationWithTheSameData() throws Exception {
        dispatcher.dispatch(row());

        verify(creditCardProducer).publishTransactionConfirmed(confirmed);
    }

    @Test
    @DisplayName("Deve deixar o erro do producer subir, para a linha continuar pendente")
    void shouldLetTheFailureOfTheProducerGoUpSoTheRowStaysPending() {
        doThrow(new IllegalStateException("kafka fora do ar")).when(creditCardProducer)
                .publishTransactionConfirmed(any());

        assertThrows(IllegalStateException.class, () -> dispatcher.dispatch(row()));
    }

    private OutboxEvent row() {
        OutboxEvent row = new OutboxEvent();
        row.setType(TransactionOutboxEventType.TRANSACTION_CONFIRMED);
        row.setAggregateId(confirmed.transactionId().toString());
        row.setPayload(objectMapper.valueToTree(confirmed));
        return row;
    }
}
