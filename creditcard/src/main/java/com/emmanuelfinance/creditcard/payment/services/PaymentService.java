package com.emmanuelfinance.creditcard.payment.services;

import com.emmanuelfinance.creditcard.creditcard.CreditCard;
import com.emmanuelfinance.creditcard.creditcard.CreditCardRepository;
import com.emmanuelfinance.creditcard.creditcard.CreditCardSelector;
import com.emmanuelfinance.creditcard.invoice.Invoice;
import com.emmanuelfinance.creditcard.invoice.exceptions.InvoiceDomainException;
import com.emmanuelfinance.creditcard.invoice.exceptions.InvoiceErrorCode;
import com.emmanuelfinance.creditcard.invoice.repositories.InvoiceRepository;
import com.emmanuelfinance.creditcard.invoice.selectors.InvoiceSelector;
import com.emmanuelfinance.creditcard.payment.dto.PaymentPartialDTO;
import com.emmanuelfinance.creditcard.payment.dto.PaymentTotalDTO;
import com.emmanuelfinance.creditcard.payment.exceptions.PaymentDomainException;
import com.emmanuelfinance.creditcard.payment.exceptions.PaymentErrorCode;
import com.emmanuelfinance.creditcard.outbox.OutboxService;
import com.emmanuelfinance.creditcard.payment.utils.PaymentUtils;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.account.AccountClient;
import com.emmanuelfinance.shared.modules.account.AccountOwnershipValidator;
import com.emmanuelfinance.shared.modules.account.dto.AccountSummaryInternalDTO;
import com.emmanuelfinance.shared.modules.creditcard.enums.InvoiceStatusEnum;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentDTO;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentFailedEvent;
import com.emmanuelfinance.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PaymentService {

    private final CreditCardRepository creditCardRepository;
    private final CreditCardSelector creditCardSelector;
    private final InvoiceRepository invoiceRepository;
    private final ProcessedEventService processedEventService;
    private final OutboxService outboxService;
    private final PaymentUtils utils;

    // a conta não foi debitada: a fatura volta a dever o valor e o limite devolvido sai de novo
    @Transactional
    public void revertPayment(InvoicePaymentFailedEvent event) {
        if (processedEventService.alreadyProcessed(event.eventId())) {
            return;
        }
        processedEventService.markAsProcessed(event.eventId());

        // o cartão é travado antes da fatura, na mesma ordem das compras, para um não travar o outro
        CreditCard creditCard = creditCardSelector.getCreditCardByIdForUpdate(event.creditCardId());
        Invoice invoice = invoiceRepository.findById(event.invoiceId())
                .orElseThrow(() -> new InvoiceDomainException(InvoiceErrorCode.INVOICE_NOT_FOUND));
        invoice.setAmountPaid(invoice.getAmountPaid().subtract(event.amount()).max(BigDecimal.ZERO));
        invoice.setStatus(InvoiceStatusEnum.OPEN);
        invoiceRepository.saveAndFlush(invoice);
        outboxService.invoiceChanged(invoice);

        // desfazer nunca é recusado, mesmo que o limite fique negativo, senão os valores não fecham mais
        creditCard.setAvailableLimit(creditCard.getAvailableLimit().subtract(event.amount()));
        creditCardRepository.saveAndFlush(creditCard);
        outboxService.creditCardChanged(creditCard);
    }

    @Transactional
    public void totalInvoicePayment(UUID creditCardId, UUID invoiceId, PaymentTotalDTO data) {
        utils.invoicePayment(creditCardId, invoiceId, data.accountId(), null);
    }

    @Transactional
    public void partialInvoicePayment(UUID creditCardId, UUID invoiceId, PaymentPartialDTO data) {
        utils.invoicePayment(creditCardId, invoiceId, data.accountId(), data.amount());
    }
}
