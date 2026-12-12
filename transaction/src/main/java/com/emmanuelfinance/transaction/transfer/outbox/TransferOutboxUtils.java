package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferDeletedAndRestoreEventDTO;
import com.emmanuelfinance.transaction.transfer.Transfer;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Component
public class TransferOutboxUtils {

    /**
     * Diz se a transferência está esperando a conta mover o dinheiro.
     *
     * @param transfer a transferência a conferir
     * @return {@code true} quando o status é PROCESSING
     */
    public boolean isProcessing(Transfer transfer) {
        return transfer.getStatus() == StatusTransactionEnum.PROCESSING;
    }

    /**
     * Diz se a transferência já moveu o dinheiro entre as contas.
     *
     * @param transfer a transferência a conferir
     * @return {@code true} quando o status é PAID
     */
    public boolean isPaid(Transfer transfer) {
        return transfer.getStatus() == StatusTransactionEnum.PAID;
    }

    /**
     * Diz se a alteração mudou algo que mexe no saldo.
     *
     * @param transfer a transferência já com os dados novos
     * @param oldSourceId a conta de origem antes da alteração
     * @param oldDestinationId a conta de destino antes da alteração
     * @param oldAmount o valor antes da alteração
     * @return {@code true} quando a origem, o destino ou o valor mudou
     */
    public boolean balanceChanged(Transfer transfer, UUID oldSourceId, UUID oldDestinationId, BigDecimal oldAmount) {
        // trocar só a descrição não mexe em saldo nenhum
        return !oldSourceId.equals(transfer.getSourceAccountId())
                || !oldDestinationId.equals(transfer.getDestinationAccountId())
                || oldAmount.compareTo(transfer.getAmount()) != 0;
    }

    /**
     * Monta o aviso de exclusão ou de restauração; os dois levam os mesmos dados.
     *
     * @param transfer a transferência excluída ou restaurada
     * @return o aviso com um {@code eventId} novo, para quem recebe ignorar a mensagem repetida
     */
    public TransferDeletedAndRestoreEventDTO deletedAndRestoreEvent(Transfer transfer) {
        return new TransferDeletedAndRestoreEventDTO(
                transfer.getId(),
                transfer.getSourceAccountId(),
                transfer.getDestinationAccountId(),
                transfer.getAmount(),
                UUID.randomUUID()
        );
    }
}
