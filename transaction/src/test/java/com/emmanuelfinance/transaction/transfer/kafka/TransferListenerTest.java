package com.emmanuelfinance.transaction.transfer.kafka;

import com.emmanuelfinance.shared.enums.FailedOperationEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferConfirmedEvent;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferFailedEvent;
import com.emmanuelfinance.transaction.transfer.services.TransferConfirmationService;
import com.emmanuelfinance.transaction.transfer.services.TransferFailureService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferListener")
class TransferListenerTest {

    @Mock
    private TransferFailureService transferFailureService;

    @Mock
    private TransferConfirmationService transferConfirmationService;

    @InjectMocks
    private TransferListener transferListener;

    @Test
    @DisplayName("Deve repassar o aviso de confirmação para o service")
    void shouldDelegateTheConfirmationFromTheListener() {
        TransferConfirmedEvent event = new TransferConfirmedEvent(UUID.randomUUID(), UUID.randomUUID());

        transferListener.handleTransferConfirmed(event);

        verify(transferConfirmationService).confirm(event);
    }

    @Test
    @DisplayName("Deve deixar o erro da confirmação subir, para o Kafka tratar a mensagem")
    void shouldPropagateTheConfirmationError() {
        TransferConfirmedEvent event = new TransferConfirmedEvent(UUID.randomUUID(), UUID.randomUUID());
        doThrow(new IllegalStateException("falhou")).when(transferConfirmationService).confirm(event);

        assertThrows(IllegalStateException.class, () -> transferListener.handleTransferConfirmed(event));
    }

    @Test
    @DisplayName("Deve repassar o evento de falha para o service")
    void shouldDelegateTheFailureFromTheListener() {
        TransferFailedEvent event = new TransferFailedEvent(
                UUID.randomUUID(), FailedOperationEnum.CREATE, null, null, null);

        transferListener.handleTransferFailed(event);

        verify(transferFailureService).compensate(event);
    }
}
