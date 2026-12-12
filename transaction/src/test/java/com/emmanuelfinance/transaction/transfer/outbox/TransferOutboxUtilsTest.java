package com.emmanuelfinance.transaction.transfer.outbox;

import com.emmanuelfinance.shared.modules.transaction.transaction.enums.StatusTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transfer.kafka.dto.TransferDeletedAndRestoreEventDTO;
import com.emmanuelfinance.transaction.transfer.Transfer;
import com.emmanuelfinance.transaction.transfer.TransferTestDataBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Deve conferir o status e montar os avisos da transferência")
class TransferOutboxUtilsTest {

    private final TransferOutboxUtils utils = new TransferOutboxUtils();
    private final Transfer transfer = TransferTestDataBuilder.paidTransfer();

    @Test
    @DisplayName("Deve dizer se a transferência está processando ou paga")
    void shouldTellTheStatus() {
        assertTrue(utils.isPaid(transfer));
        assertFalse(utils.isProcessing(transfer));

        transfer.setStatus(StatusTransactionEnum.PROCESSING);

        assertTrue(utils.isProcessing(transfer));
        assertFalse(utils.isPaid(transfer));
    }

    @Test
    @DisplayName("Não deve ver mudança de saldo quando origem, destino e valor ficaram iguais")
    void shouldNotSeeABalanceChangeWhenNothingMoved() {
        // 100 e 100.00 são o mesmo valor, só com escala diferente
        assertFalse(utils.balanceChanged(transfer, transfer.getSourceAccountId(),
                transfer.getDestinationAccountId(), new BigDecimal("100")));
    }

    @Test
    @DisplayName("Deve ver mudança de saldo quando a origem, o destino ou o valor mudou")
    void shouldSeeABalanceChangeWhenSomethingMoved() {
        UUID source = transfer.getSourceAccountId();
        UUID destination = transfer.getDestinationAccountId();

        assertTrue(utils.balanceChanged(transfer, UUID.randomUUID(), destination, transfer.getAmount()));
        assertTrue(utils.balanceChanged(transfer, source, UUID.randomUUID(), transfer.getAmount()));
        assertTrue(utils.balanceChanged(transfer, source, destination, BigDecimal.ONE));
    }

    @Test
    @DisplayName("Deve montar o aviso de exclusão e restauração com os dados da transferência e um eventId novo")
    void shouldBuildTheDeletedAndRestoreEvent() {
        TransferDeletedAndRestoreEventDTO event = utils.deletedAndRestoreEvent(transfer);

        assertEquals(transfer.getId(), event.transferId());
        assertEquals(transfer.getSourceAccountId(), event.sourceAccountId());
        assertEquals(transfer.getDestinationAccountId(), event.destinationAccountId());
        assertEquals(transfer.getAmount(), event.amount());
        assertNotNull(event.eventId());
        assertNotEquals(event.eventId(), utils.deletedAndRestoreEvent(transfer).eventId());
    }
}
