package com.emmanuelfinance.creditcard.outbox;

import com.emmanuelfinance.creditcard.creditcard.CreditCard;
import com.emmanuelfinance.creditcard.invoice.Invoice;
import com.emmanuelfinance.creditcard.invoice.InvoiceItem;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentDTO;
import com.emmanuelfinance.shared.outbox.dtos.OutboxEventSavedDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final OutboxEventFactory outboxEventFactory;

    public void invoicePayment(InvoicePaymentDTO invoicePaymentDTO) {
        register(outboxEventFactory.createdInvoicePayment(invoicePaymentDTO));
    }

    public void transactionConfirmed(UUID transactionId) {
        register(outboxEventFactory.transactionConfirmedEvent(transactionId));
    }

    // create, update, restore and update limit
    public void creditCardChanged(CreditCard creditCard) {
        register(outboxEventFactory.creditCardSnapshot(creditCard, creditCard.isDeleted()));
    }

    // delete
    public void creditCardDeleted(CreditCard creditCard) {
        register(outboxEventFactory.creditCardSnapshot(creditCard, true));
    }

    public void invoiceChanged(Invoice invoice) {
        register(outboxEventFactory.invoiceSnapshot(invoice, false));
    }

    public void invoiceDeleted(Invoice invoice) {
        register(outboxEventFactory.invoiceSnapshot(invoice, true));
    }

    public void invoiceItemChanged(InvoiceItem invoiceItem) {
        register(outboxEventFactory.invoiceItemSnapshot(invoiceItem, false));
    }

    public void invoiceItemDeleted(InvoiceItem invoiceItem) {
        register(outboxEventFactory.invoiceItemSnapshot(invoiceItem, true));
    }

    private void register(OutboxEvent... outboxEvents) {
        outboxEventRepository.saveAll(List.of(outboxEvents));

        for (OutboxEvent outboxEvent : outboxEvents) {
            log.debug("Outbox: {} registrado para o id {} (aguardando o commit)",
                    outboxEvent.getType(), outboxEvent.getAggregateId());
        }

        applicationEventPublisher.publishEvent(new OutboxEventSavedDTO());
    }
}
