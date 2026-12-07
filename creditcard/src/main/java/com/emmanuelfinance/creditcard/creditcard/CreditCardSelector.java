package com.emmanuelfinance.creditcard.creditcard;

import com.emmanuelfinance.shared.modules.creditcard.exceptions.CreditCardNotFound;
import com.emmanuelfinance.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CreditCardSelector {

    private final CreditCardRepository creditCardRepository;
    private final SecurityUtils securityUtils;


    public CreditCard getCreditCardById(UUID cardId) {
        UUID userId = securityUtils.getCurrentUserId();
        CreditCard creditCard = creditCardRepository.findByIdAndUserIdAndDeletedFalse(cardId, userId)
                .orElseThrow(() -> new CreditCardNotFound());

        return creditCard;
    }

    public CreditCard getCreditCardById(UUID cardId, UUID userId) {
        CreditCard creditCard = creditCardRepository.findByIdAndUserIdAndDeletedFalse(cardId, userId)
                .orElseThrow(() -> new CreditCardNotFound());

        return creditCard;
    }

    public CreditCard getCreditCardByIdInternal(UUID cardId) {
        CreditCard creditCard = creditCardRepository.findById(cardId)
                .orElseThrow(CreditCardNotFound::new);

        return creditCard;
    }

    // trava o cartão até o fim da transação, para duas mudanças no limite não partirem do mesmo valor
    public CreditCard getCreditCardByIdForUpdate(UUID cardId) {
        return creditCardRepository.findForUpdateById(cardId)
                .orElseThrow(CreditCardNotFound::new);
    }

    // trava o cartão até o fim da transação, para duas mudanças no limite não partirem do mesmo valor
    public CreditCard getCreditCardByUserIdAndIdForUpdate(UUID cardId) {
        UUID userId = securityUtils.getCurrentUserId();

        return creditCardRepository.findForUpdateByIdAndUserId(cardId, userId)
                .orElseThrow(CreditCardNotFound::new);
    }

    public CreditCard getCreditCardByIdIncludingDeleted(UUID cardId) {
        UUID userId = securityUtils.getCurrentUserId();

        CreditCard creditCard = creditCardRepository.findByIdAndUserId(cardId, userId)
                .orElseThrow(() -> new CreditCardNotFound());

        return creditCard;
    }

    public List<CreditCard> findDeactivatedByAccountId(UUID accountId) {
        return creditCardRepository.findByAccountIdAndDeactivatedByAccountTrue(accountId);
    }

    public List<CreditCard> findByAccountId(UUID accountId) {
        List<CreditCard> cards = creditCardRepository.findByAccountId(
                accountId
        );

        return cards;
    }
}
