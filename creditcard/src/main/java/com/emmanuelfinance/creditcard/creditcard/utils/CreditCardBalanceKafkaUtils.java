package com.emmanuelfinance.creditcard.creditcard.utils;

import com.emmanuelfinance.creditcard.creditcard.CreditCard;
import com.emmanuelfinance.creditcard.creditcard.exceptions.CreditCardDomainException;
import com.emmanuelfinance.creditcard.creditcard.exceptions.CreditCardErrorCode;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class CreditCardBalanceKafkaUtils {

    private final ProcessedEventService processedEventService;

    // a conferência feita antes da compra pode estar desatualizada, então quem garante o limite é o próprio cartão.
    // o erro desfaz tudo e faz a transação ser marcada como falha
    public void takeFromLimit(CreditCard creditCard, BigDecimal amount) {
        BigDecimal newLimit = creditCard.getAvailableLimit().subtract(amount);

        if (newLimit.signum() < 0) {
            throw new CreditCardDomainException(CreditCardErrorCode.INSUFFICIENT_LIMIT);
        }

        creditCard.setAvailableLimit(newLimit);
    }

    // o kafka pode entregar o mesmo aviso mais de uma vez, e o limite e a fatura só podem mudar na primeira
    public boolean alreadyProcessed(UUID eventId) {
        if (processedEventService.alreadyProcessed(eventId)) {
            log.warn("Aviso {} já processado, ignorado.", eventId);
            return true;
        }

        processedEventService.markAsProcessed(eventId);
        return false;
    }
}
