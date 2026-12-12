package com.emmanuelfinance.transaction.transaction.outbox;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionCreatedEvent;
import com.emmanuelfinance.shared.modules.transaction.transaction.kafka.dto.TransactionDeletedAndRestoreEvent;
import com.emmanuelfinance.transaction.transaction.Transaction;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

@Component
public class TransactionOutboxUtils {

    /**
     * Diz se a transação está esperando a conta ou o cartão aplicar o valor.
     *
     * @param transaction a transação a conferir
     * @return {@code true} quando o status é PROCESSING
     */
    public boolean isProcessing(Transaction transaction) {
        return transaction.getStatus() == StatusTransactionEnum.PROCESSING;
    }

    /**
     * Diz se a transação já mexeu no saldo ou no limite.
     *
     * @param transaction a transação a conferir
     * @return {@code true} quando o status é PAID
     */
    public boolean isPaid(Transaction transaction) {
        return transaction.getStatus() == StatusTransactionEnum.PAID;
    }

    /**
     * Monta o aviso de criação, que faz a conta ou o cartão aplicar o valor e confirmar.
     *
     * @param transaction a transação criada
     * @return o aviso com um {@code eventId} novo, para quem recebe ignorar a mensagem repetida
     */
    public TransactionCreatedEvent createdEvent(Transaction transaction) {
        return new TransactionCreatedEvent(
                transaction.getId(),
                transaction.getAccountId(),
                transaction.getCreditCardId(),
                transaction.getUserId(),
                transaction.getAmount(),
                transaction.getInstallmentsCount(),
                transaction.getType(),
                transaction.getStatus(),
                dateOrNow(transaction),
                UUID.randomUUID()
        );
    }

    /**
     * Monta o aviso de exclusão ou de restauração; os dois levam os mesmos dados.
     *
     * @param transaction a transação excluída ou restaurada
     * @return o aviso com um {@code eventId} novo, para quem recebe ignorar a mensagem repetida
     */
    public TransactionDeletedAndRestoreEvent deletedAndRestoreEvent(Transaction transaction) {
        return new TransactionDeletedAndRestoreEvent(
                transaction.getId(),
                transaction.getAccountId(),
                transaction.getCreditCardId(),
                transaction.getUserId(),
                transaction.getAmount(),
                transaction.getInstallmentsCount(),
                transaction.getType(),
                transaction.getStatus(),
                dateOrNow(transaction),
                UUID.randomUUID()
        );
    }

    // transações antigas podem estar sem data (ef-82), e o cartão precisa de uma para escolher a fatura
    private LocalDateTime dateOrNow(Transaction transaction) {
        return transaction.getDate() != null ? transaction.getDate() : LocalDateTime.now();
    }
}
