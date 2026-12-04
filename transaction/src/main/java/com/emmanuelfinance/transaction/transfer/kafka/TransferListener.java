package com.emmanuelfinance.transaction.transfer.kafka;

import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferConfirmedEvent;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferFailedEvent;
import com.emmanuelfinance.transaction.transfer.services.TransferConfirmationService;
import com.emmanuelfinance.transaction.transfer.services.TransferFailureService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class TransferListener {

    private final TransferFailureService transferFailureService;
    private final TransferConfirmationService transferConfirmationService;

    @KafkaListener(topics = "transfer-confirmed-topic", groupId = "transaction-service-group")
    public void handleTransferConfirmed(TransferConfirmedEvent event) {
        log.info("Confirmação da transferência {}", event.transferId());

        transferConfirmationService.confirm(event);
    }

    // a conta avisa por aqui a transferência que não conseguiu aplicar
    @KafkaListener(topics = "transfer-failed-topic", groupId = "transaction-service-group")
    public void handleTransferFailed(TransferFailedEvent event) {
        log.info("Falha na operação {} da transferência {}", event.operation(), event.transferId());

        transferFailureService.compensate(event);
    }
}
