package com.emmanuelfinance.transaction.transfer.kafka;

import com.emmanuelfinance.shared.enums.FailedOperationEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferFailedEvent;
import com.emmanuelfinance.transaction.transfer.services.TransferFailureService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferListener")
class TransferListenerTest {

    @Mock
    private TransferFailureService transferFailureService;

    @InjectMocks
    private TransferListener transferListener;

    @Test
    @DisplayName("Deve repassar o evento de falha para o service")
    void shouldDelegateTheFailureFromTheListener() {
        TransferFailedEvent event = new TransferFailedEvent(
                UUID.randomUUID(), FailedOperationEnum.CREATE, null, null, null);

        transferListener.handleTransferFailed(event);

        verify(transferFailureService).compensate(event);
    }
}
