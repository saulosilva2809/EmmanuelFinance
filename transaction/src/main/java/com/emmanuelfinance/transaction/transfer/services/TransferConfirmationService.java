package com.emmanuelfinance.transaction.transfer.services;

import com.emmanuelfinance.shared.kafka.ProcessedEventService;
import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferConfirmedEvent;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferRepository;
import com.emmanuelfinance.transaction.transfer.TransferSelector;
import com.emmanuelfinance.transaction.transfer.outbox.TransferOutbox;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransferConfirmationService {

    private final TransferSelector transferSelector;
    private final TransferRepository transferRepository;
    private final TransferOutbox transferOutbox;
    private final ProcessedEventService processedEventService;

    /**
     * Marca como paga uma transferência que a conta já aplicou.
     *
     * <p>Regras:
     * <ul>
     *     <li>A transferência fica travada enquanto muda</li>
     *     <li>Cada aviso vale uma única vez, mesmo que o Kafka o entregue repetido</li>
     *     <li>Só uma transferência que ainda está processando passa a paga; se ela já falhou, o aviso é ignorado</li>
     *     <li>A transferência paga é registrada no Outbox na mesma transação, para atualizar o Mongo</li>
     * </ul>
     *
     * @param event aviso de que o valor da transferência foi movido
     */
    @Transactional
    public void confirm(TransferConfirmedEvent event) {
        if (processedEventService.alreadyProcessed(event.eventId())) {
            log.warn("Aviso {} já processado, ignorado.", event.eventId());
            return;
        }

        // a anotação entra na mesma transação da mudança, então um erro desfaz os dois
        processedEventService.markAsProcessed(event.eventId());

        // trava a linha, para ninguém mudar a transferência enquanto ela é confirmada
        Transfer transfer = transferSelector.getTransferByIdForUpdate(event.transferId());

        // a falha pode ter chegado antes, então só vale a confirmação de uma transferência que ainda processa
        if (!StatusTransactionEnum.PROCESSING.equals(transfer.getStatus())) {
            log.debug("Confirmação ignorada: a transferência {} não está mais processando", transfer.getId());
            return;
        }

        transfer.setStatus(StatusTransactionEnum.PAID);

        // saveAndFlush antes da foto, para o updatedAt já estar preenchido
        transferRepository.saveAndFlush(transfer);
        transferOutbox.transferChanged(transfer);
    }
}
