package com.emmanuelfinance.creditcard.outbox;

import com.emmanuelfinance.creditcard.creditcard.kafka.CreditCardProducer;
import com.emmanuelfinance.creditcard.outbox.enums.TransactionOutboxEventType;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.shared.outbox.BaseOutboxEvent;
import com.emmanuelfinance.shared.outbox.OutboxDispatcher;
import com.emmanuelfinance.shared.outbox.enums.OutboxEventType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TransactionOutboxDispatcher implements OutboxDispatcher {

    private final ObjectMapper objectMapper;
    private final CreditCardProducer creditCardProducer;

    @Override
    public boolean supports(OutboxEventType type) {
        return TransactionOutboxEventType.TRANSACTION_CONFIRMED.is(type);
    }

    @Override
    public void dispatch(BaseOutboxEvent outboxEvent) throws JsonProcessingException {
        TransactionConfirmedEvent event = objectMapper.treeToValue(
                outboxEvent.getPayload(), TransactionConfirmedEvent.class);

        creditCardProducer.publishTransactionConfirmed(event);
    }
}
