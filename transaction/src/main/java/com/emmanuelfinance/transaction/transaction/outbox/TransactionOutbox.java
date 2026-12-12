package com.emmanuelfinance.transaction.transaction.outbox;

import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.payment.InvoicePaymentFailedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionUpdatedEvent;
import com.emmanuelfinance.shared.outbox.enums.OutboxEventType;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.outbox.OutboxService;
import com.emmanuelfinance.transaction.transaction.Transaction;
import com.emmanuelfinance.transaction.transaction.TransactionMapper;
import com.emmanuelfinance.transaction.transaction.outbox.enums.TransactionEventOutboxEventType;
import com.emmanuelfinance.transaction.transaction.outbox.enums.TransactionOutboxEventType;
import com.emmanuelfinance.transaction.transaction.query.TransactionDocument;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class TransactionOutbox {

    private final OutboxService outboxService;
    private final OutboxEventFactory outboxEventFactory;
    private final TransactionMapper transactionMapper;
    private final TransactionOutboxUtils utils;

    /**
     * Registra a criação de uma transação: na criação, no "pagar agora" e na agendada que chegou a hora.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre</li>
     *     <li>O aviso de criação só vai se a transação está PROCESSING</li>
     * </ul>
     *
     * @param transaction a transação já salva
     */
    public void transactionCreated(Transaction transaction) {
        registerSnapshot(transaction, false);

        // só a que está processando avisa: é a conta ou o cartão que vai aplicar o valor e confirmá-la.
        // a agendada ainda está pendente e avisa quando for executada
        if (utils.isProcessing(transaction)) {
            register(TransactionEventOutboxEventType.TRANSACTION_CREATED, transaction.getId(), utils.createdEvent(transaction));
        }
    }

    /**
     * Registra a transação criada para pagar uma fatura.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre</li>
     *     <li>O aviso do pagamento só vai se a transação está PROCESSING</li>
     * </ul>
     *
     * @param transaction a transação do pagamento, já salva
     */
    public void invoicePaymentCreated(Transaction transaction) {
        registerSnapshot(transaction, false);

        if (utils.isProcessing(transaction)) {
            register(TransactionEventOutboxEventType.INVOICE_PAYMENT_CREATED, transaction.getId(), utils.createdEvent(transaction));
        }
    }

    /**
     * Registra a alteração de uma transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre</li>
     *     <li>O aviso de alteração só vai se a transação está PAID, com os valores de antes e de depois</li>
     * </ul>
     *
     * @param transaction a transação já com os dados novos
     * @param oldAccountId a conta antes da alteração
     * @param oldAmount o valor antes da alteração
     * @param oldType o tipo antes da alteração
     * @param oldStatus o status antes da alteração
     */
    public void transactionUpdated(
            Transaction transaction,
            UUID oldAccountId,
            BigDecimal oldAmount,
            TypeTransactionEnum oldType,
            StatusTransactionEnum oldStatus
    ) {
        registerSnapshot(transaction, false);

        // só a paga já mexeu no saldo; o aviso leva o antes e o depois para a conta desfazer o antigo e aplicar o novo
        if (utils.isPaid(transaction)) {
            register(TransactionEventOutboxEventType.TRANSACTION_UPDATED, transaction.getId(), new TransactionUpdatedEvent(
                    transaction.getId(),
                    oldAccountId,
                    transaction.getAccountId(),
                    transaction.getUserId(),
                    oldAmount,
                    transaction.getAmount(),
                    oldType,
                    transaction.getType(),
                    oldStatus,
                    transaction.getStatus(),
                    UUID.randomUUID()
            ));
        }
    }

    /**
     * Registra a exclusão de uma transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre, marcada como excluída</li>
     *     <li>O aviso de exclusão só vai se a transação está PAID, para a conta ou o cartão devolver o valor</li>
     * </ul>
     *
     * @param transaction a transação excluída
     */
    public void transactionDeleted(Transaction transaction) {
        // a entidade apagada pelo repositório continua sem a marca, então a foto recebe a exclusão aqui
        registerSnapshot(transaction, true);

        // só a paga tirou dinheiro da conta ou do limite, então só ela tem o que devolver
        if (utils.isPaid(transaction)) {
            register(TransactionEventOutboxEventType.TRANSACTION_DELETED, transaction.getId(), utils.deletedAndRestoreEvent(transaction));
        }
    }

    /**
     * Registra a restauração de uma transação.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre, de novo sem a marca de excluída</li>
     *     <li>O aviso de restauração só vai se a transação está PAID, para a conta ou o cartão aplicar o valor de novo</li>
     * </ul>
     *
     * @param transaction a transação restaurada
     */
    public void transactionRestored(Transaction transaction) {
        registerSnapshot(transaction, false);

        if (utils.isPaid(transaction)) {
            register(TransactionEventOutboxEventType.TRANSACTION_RESTORED, transaction.getId(), utils.deletedAndRestoreEvent(transaction));
        }
    }

    /**
     * Registra só a foto do Mongo, sem aviso: usado na confirmação e na compensação.
     *
     * @param transaction a transação como está no banco
     */
    public void transactionChanged(Transaction transaction) {
        // a confirmação e a compensação já são a resposta da conta ou do cartão, e avisar de volta faria o valor andar de novo
        registerSnapshot(transaction, transaction.isDeleted());
    }

    /**
     * Registra o aviso de que o pagamento de uma fatura falhou, para o cartão desfazê-lo.
     *
     * @param event o aviso já montado
     */
    public void invoicePaymentFailedEvent(InvoicePaymentFailedEvent event) {
        register(TransactionEventOutboxEventType.INVOICE_PAYMENT_FAILED, event.eventId(), event);
    }

    // a foto leva a transação inteira, para o mongo mostrar o mesmo que o postgres
    private void registerSnapshot(Transaction transaction, boolean deleted) {
        TransactionDocument snapshot = transactionMapper.toDocument(transaction);
        snapshot.setDeleted(deleted);

        register(TransactionOutboxEventType.TRANSACTION_CHANGED, transaction.getId(), snapshot);
    }

    private void register(OutboxEventType type, UUID aggregateId, Object payload) {
        outboxService.register(outboxEventFactory.create(type, aggregateId, payload));
    }
}
