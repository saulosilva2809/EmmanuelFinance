package com.emmanuelfinance.transaction.transfer.kafka;

import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferCreatedEventDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TransferProducer")
class TransferProducerTest {

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @InjectMocks
    private TransferProducer transferProducer;

    private final TransferCreatedEventDTO event = new TransferCreatedEventDTO(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN, UUID.randomUUID());

    @Test
    @DisplayName("Deve publicar a transferência em transfer-created-topic usando o id como chave")
    void shouldPublishTheTransferUsingItsIdAsKey() {
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        transferProducer.publishTransferCreated(event);

        verify(kafkaTemplate).send("transfer-created-topic", event.transferId().toString(), event);
    }

    @Test
    @DisplayName("Deve lançar erro quando o Kafka não confirmar, para o Outbox manter a linha pendente")
    void shouldThrowWhenKafkaDoesNotConfirm() {
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("kafka fora do ar")));

        assertThrows(CompletionException.class, () -> transferProducer.publishTransferCreated(event));
    }
}
