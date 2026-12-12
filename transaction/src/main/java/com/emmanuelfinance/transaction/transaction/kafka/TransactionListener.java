package com.emmanuelfinance.transaction.transaction.kafka;

import com.emmanuelfinance.shared.modules.account.dto.AccountEventDTO;
import com.emmanuelfinance.shared.modules.account.enums.StatusEventEnum;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionFailedEvent;
import com.emmanuelfinance.transaction.transaction.services.TransactionConfirmationService;
import com.emmanuelfinance.transaction.transaction.services.TransactionFailureService;
import com.emmanuelfinance.transaction.transaction.services.TransactionServiceInternal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class TransactionListener {

    private final TransactionFailureService transactionFailureService;
    private final TransactionServiceInternal transactionServiceInternal;

    // a conta ou o cartão avisa por aqui que aplicou o valor
    @KafkaListener(topics = "transaction-confirmed-topic", groupId = "transaction-service-group")
    public void handleTransactionConfirmed(TransactionConfirmedEvent event) {
        log.info("Confirmação da transação {}", event.transactionId());

        transactionServiceInternal.confirmTransaction(event);
    }

    // a conta ou o cartão avisa por aqui o que não conseguiu aplicar
    @KafkaListener(topics = "transaction-failed-topic", groupId = "transaction-service-group")
    public void handleTransactionFailed(TransactionFailedEvent event) {
        log.info("Falha na operação {} da transação {}", event.operation(), event.transactionId());

        transactionFailureService.compensate(event);
    }

    @KafkaListener(
            topics = "created-invoice-payment-topic",
            groupId = "transaction-service-group"
    )
    public void handleCreditCardInvoicePayment(InvoicePaymentDTO data) {
        log.info("Pagamento de fatura do cartão de crédito. Credit Card ID: {}", data.creditCardId());

        transactionServiceInternal.createTransactionRelatedToInvoicePayment(data);
    }

    @KafkaListener(
            topics = "account-events",
            groupId = "transaction-service-group"
    )
    public void handleAccountDeleted(AccountEventDTO event) {
        log.info("Recebendo evento de conta, verificando o tipo do evento: {}", event.status());

        if (event.status() == StatusEventEnum.DELETED) {
            transactionServiceInternal.cancelScheduledTransactions(event.accountId());
        }
    }
}
