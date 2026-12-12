package com.emmanuelfinance.transaction.transaction.services;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.category.CategoryClientCacheService;
import com.emmanuelfinance.shared.modules.category.dtos.CategorySummaryDTO;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.dtos.TransactionSummaryDTO;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionConfirmedEvent;
import com.emmanuelfinance.shared.security.SecurityUtils;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.TransactionRepository;
import com.emmanuelfinance.transaction.transaction.TransactionSelector;
import com.emmanuelfinance.transaction.transaction.dtos.CreateTransactionDTO;
import com.emmanuelfinance.transaction.transaction.dtos.IdempotencyDataDTO;
import com.emmanuelfinance.transaction.transaction.outbox.TransactionOutbox;
import com.emmanuelfinance.transaction.transaction.services.scheduler.TransactionSchedulerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionServiceInternal {

    private final TransactionSelector transactionSelector;
    private final CategoryClientCacheService categoryClientCacheService;
    private final TransactionMapper transactionMapper;
    private final TransactionRepository transactionRepository;
    private final IdempotencyService idempotencyService;
    private final TransactionOutbox transactionOutbox;
    private final SecurityUtils securityUtils;
    private final ProcessedEventService processedEventService;
    private final TransactionSchedulerService transactionSchedulerService;

    public boolean isCategoryUsed(UUID categoryId) {
        return transactionRepository.existsByCategoryIdAndUserId(categoryId, securityUtils.getCurrentUserId());
    }

    public TransactionSummaryDTO getSummaryDTO(UUID transactionId) {
        // só o dono recebe o resumo
        Transaction transaction = transactionSelector.getTransactionById(transactionId);

        // transações de pagamento de fatura não têm categoria
        CategorySummaryDTO category = transaction.getCategoryId() != null
                ? categoryClientCacheService.getCategorySummaryDTO(transaction.getCategoryId())
                : null;

        return new TransactionSummaryDTO(
                category,
                transaction.getAmount(),
                transaction.getStatus(),
                transaction.getType()
        );
    }

    @Transactional
    public void createTransactionRelatedToInvoicePayment(InvoicePaymentDTO data) {
        String idempotencyKey = idempotencyService.generateKey(IdempotencyDataDTO.builder()
                .userId(data.userId())
                .referenceId(data.paymentId())
                .build());

        // o kafka pode entregar o mesmo pagamento duas vezes: a chave da fatura mostra se ele já foi processado
        if (transactionRepository.existsByIdempotencyKey(idempotencyKey)) {
            log.warn("Pagamento da fatura {} já processado, evento ignorado.", data.invoiceId());
            return;
        }

        String description = "Transação referente ao pagamento da fatura do mês %02d/%d do cartão %s".formatted(
                data.month(), data.year(), data.creditCardName()
        );

        CreateTransactionDTO createTransactionDTO = new CreateTransactionDTO(
                data.accountId(),
                data.creditCardId(),
                null,
                description,
                data.totalPaid(),
                1,
                false,
                LocalDateTime.now(),
                TypeTransactionEnum.EXPENSE
        );

        Transaction transaction = transactionMapper.toEntity(createTransactionDTO);
        transaction.setAmount(data.totalPaid());
        transaction.setUserId(data.userId());
        // guarda a fatura para poder desfazer o pagamento se a conta não for debitada
        transaction.setInvoiceId(data.invoiceId());
        transaction.setStatus(StatusTransactionEnum.PROCESSING);
        transaction.setIdempotencyKey(idempotencyKey);

        transactionRepository.save(transaction);
        transactionOutbox.invoicePaymentCreated(transaction);
    }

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
    public void confirmTransaction(TransactionConfirmedEvent event) {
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

    @Transactional
    public void cancelScheduledTransactions(UUID accountId) {
        List<Transaction> transactions = transactionSelector.getByScheduledTrueAndAccountId(accountId);

        List<Transaction> pendingTransactions = transactions.stream()
                        .filter(transaction -> transaction.getStatus().equals(StatusTransactionEnum.PENDING))
                        .toList();

        pendingTransactions.stream()
                .forEach(transaction -> {
                    transactionSchedulerService.cancelAfterCommit(transaction.getId());
                    transactionRepository.delete(transaction);
                    transactionOutbox.transactionDeleted(transaction);
                });
    }
}
