package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferUpdatedEventDTO;
import com.emmanuelfinance.shared.outbox.enums.OutboxEventType;
import com.emmanuelfinance.transaction.outbox.OutboxEventFactory;
import com.emmanuelfinance.transaction.outbox.OutboxService;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferMapper;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferEventOutboxEventType;
import com.emmanuelfinance.transaction.transfer.outbox.enums.TransferOutboxEventType;
import com.emmanuelfinance.transaction.transfer.query.TransferDocument;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class TransferOutbox {

    private final OutboxService outboxService;
    private final OutboxEventFactory outboxEventFactory;
    private final TransferMapper transferMapper;
    private final TransferOutboxUtils utils;

    /**
     * Registra a criação de uma transferência.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre</li>
     *     <li>O aviso de criação só vai se a transferência está PROCESSING</li>
     * </ul>
     *
     * @param transfer a transferência já salva
     */
    public void transferCreated(Transfer transfer) {
        registerSnapshot(transfer, false);

        // a criada ainda está processando: é este aviso que faz a conta mover o dinheiro e confirmar
        if (utils.isProcessing(transfer)) {
            register(TransferEventOutboxEventType.TRANSFER_CREATED, transfer.getId(), new TransferCreatedEventDTO(
                    transfer.getId(),
                    transfer.getSourceAccountId(),
                    transfer.getDestinationAccountId(),
                    transfer.getAmount(),
                    UUID.randomUUID()
            ));
        }
    }

    /**
     * Registra a alteração de uma transferência.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre</li>
     *     <li>O aviso de alteração só vai se a transferência está PAID e mudou a origem, o destino ou o valor</li>
     * </ul>
     *
     * @param transfer a transferência já com os dados novos
     * @param oldSourceId a conta de origem antes da alteração
     * @param oldDestinationId a conta de destino antes da alteração
     * @param oldAmount o valor antes da alteração
     */
    public void transferUpdated(Transfer transfer, UUID oldSourceId, UUID oldDestinationId, BigDecimal oldAmount) {
        registerSnapshot(transfer, false);

        // só a paga já moveu dinheiro; o aviso leva o antes e o depois para a conta desfazer o antigo e aplicar o novo
        if (utils.isPaid(transfer) && utils.balanceChanged(transfer, oldSourceId, oldDestinationId, oldAmount)) {
            register(TransferEventOutboxEventType.TRANSFER_UPDATED, transfer.getId(), new TransferUpdatedEventDTO(
                    transfer.getId(),
                    oldSourceId,
                    oldDestinationId,
                    oldAmount,
                    transfer.getSourceAccountId(),
                    transfer.getDestinationAccountId(),
                    transfer.getAmount(),
                    UUID.randomUUID()
            ));
        }
    }

    /**
     * Registra a exclusão de uma transferência.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre, marcada como excluída</li>
     *     <li>O aviso de exclusão só vai se a transferência está PAID, para a conta devolver o dinheiro</li>
     * </ul>
     *
     * @param transfer a transferência excluída
     */
    public void transferDeleted(Transfer transfer) {
        // a entidade apagada pelo repositório continua sem a marca, então a foto recebe a exclusão aqui
        registerSnapshot(transfer, true);

        // só a paga moveu dinheiro, então só ela tem o que devolver
        if (utils.isPaid(transfer)) {
            register(TransferEventOutboxEventType.TRANSFER_DELETED, transfer.getId(), utils.deletedAndRestoreEvent(transfer));
        }
    }

    /**
     * Registra a restauração de uma transferência.
     *
     * <p>Regras:
     * <ul>
     *     <li>A foto do Mongo vai sempre, de novo sem a marca de excluída</li>
     *     <li>O aviso de restauração só vai se a transferência está PAID, para a conta mover o dinheiro de novo</li>
     * </ul>
     *
     * @param transfer a transferência restaurada
     */
    public void transferRestored(Transfer transfer) {
        registerSnapshot(transfer, false);

        if (utils.isPaid(transfer)) {
            register(TransferEventOutboxEventType.TRANSFER_RESTORED, transfer.getId(), utils.deletedAndRestoreEvent(transfer));
        }
    }

    /**
     * Registra só a foto do Mongo, sem aviso: usado na confirmação e na compensação.
     *
     * @param transfer a transferência como está no banco
     */
    public void transferChanged(Transfer transfer) {
        // a confirmação e a compensação já são a resposta da conta, e avisar de volta faria o dinheiro andar de novo
        registerSnapshot(transfer, transfer.isDeleted());
    }

    // a foto leva a transferência inteira, para o mongo mostrar o mesmo que o postgres
    private void registerSnapshot(Transfer transfer, boolean deleted) {
        TransferDocument snapshot = transferMapper.toDocument(transfer);
        snapshot.setDeleted(deleted);

        register(TransferOutboxEventType.TRANSFER_CHANGED, transfer.getId(), snapshot);
    }

    private void register(OutboxEventType type, UUID aggregateId, Object payload) {
        outboxService.register(outboxEventFactory.create(type, aggregateId, payload));
    }
}
