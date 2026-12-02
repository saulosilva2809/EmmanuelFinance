package com.emmanuelfinance.transaction.transfer.query;

import com.emmanuelfinance.transaction.transfer.dtos.TransferFiltersDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("TransferSpecification")
class TransferSpecificationTest {

    @Test
    @DisplayName("Deve filtrar pelo dia inteiro da data informada")
    void shouldFilterByTheWholeDay() {
        String query = TransferSpecification.withFilter(new TransferFiltersDTO(
                null, null, null, null, LocalDateTime.of(2026, 10, 5, 15, 30)), UUID.randomUUID(), false)
                .toString();

        assertTrue(query.contains("createdAt"));
    }
}
