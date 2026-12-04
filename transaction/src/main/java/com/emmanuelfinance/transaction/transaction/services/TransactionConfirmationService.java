package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionConfirmationService {

    private final TransactionSelector transactionSelector;
    private final TransactionRepository transactionRepository;
    private final TransactionOutbox transactionOutbox;
    private final ProcessedEventService processedEventService;

    /**
     * Marca como paga uma transação que a conta ou o cartão já aplicou.
     *
     * <p>Regras:
     * <ul>
     *     <li>A transação fica travada enquanto muda, então uma alteração ou exclusão ao mesmo tempo espera</li>
     *     <li>Cada aviso vale uma única vez, mesmo que o Kafka o entregue repetido</li>
     *     <li>Só uma transação que ainda está processando passa a paga; se ela já falhou, o aviso é ignorado</li>
     *     <li>A transação paga é registrada no Outbox na mesma transação, para atualizar o Mongo</li>
     * </ul>
     *
     * @param event aviso de que o valor da transação foi aplicado
     */
    @Transactional
    public void confirm(TransactionConfirmedEvent event) {
        if (processedEventService.alreadyProcessed(event.eventId())) {
            log.warn("Aviso {} já processado, ignorado.", event.eventId());
            return;
        }

        // a anotação entra na mesma transação da mudança, então um erro desfaz os dois
        processedEventService.markAsProcessed(event.eventId());

        // trava a linha: se a pessoa tentar mexer na transação agora, ela espera a confirmação terminar
        Transaction transaction = transactionSelector.getTransactionByIdForUpdate(event.transactionId());

        // além do aviso repetido, a transação pode já ter falhado (a falha chegou antes da confirmação),
        // então só vale a confirmação que chega enquanto ela ainda está processando
        if (!StatusTransactionEnum.PROCESSING.equals(transaction.getStatus())) {
            log.debug("Confirmação ignorada: a transação {} não está mais processando", transaction.getId());
            return;
        }

        transaction.setStatus(StatusTransactionEnum.PAID);

        // saveAndFlush antes da foto, para o updatedAt já estar preenchido
        transactionRepository.saveAndFlush(transaction);
        transactionOutbox.transactionChanged(transaction);
    }
}
