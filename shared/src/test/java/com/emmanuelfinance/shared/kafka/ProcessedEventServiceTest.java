package com.emmanuelfinance.shared.kafka;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ProcessedEventService")
class ProcessedEventServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private ProcessedEventService processedEventService;

    private final UUID eventId = UUID.randomUUID();

    private void stubFound(int count) {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), eq(eventId))).thenReturn(count);
    }

    @Nested
    @DisplayName("Cenários do alreadyProcessed")
    class AlreadyProcessedTests {

        @Test
        @DisplayName("Deve dizer que o aviso é novo quando ele não está na tabela")
        void shouldSayANewEventIsNew() {
            stubFound(0);

            assertFalse(processedEventService.alreadyProcessed(eventId));
        }

        @Test
        @DisplayName("Deve dizer que o aviso já foi tratado quando ele está na tabela")
        void shouldSayARepeatedEventWasProcessed() {
            stubFound(1);

            assertTrue(processedEventService.alreadyProcessed(eventId));
        }

        @Test
        @DisplayName("Deve tratar como novo um aviso antigo, sem id, sem consultar o banco")
        void shouldTreatAnOldMessageWithoutIdAsNew() {
            assertFalse(processedEventService.alreadyProcessed(null));

            verifyNoInteractions(jdbcTemplate);
        }

        @Test
        @DisplayName("Não deve gravar nada, só consultar")
        void shouldOnlyReadTheTable() {
            stubFound(0);

            processedEventService.alreadyProcessed(eventId);

            verify(jdbcTemplate, never()).update(anyString(), any(), any());
        }
    }

    @Nested
    @DisplayName("Cenários do markAsProcessed")
    class MarkAsProcessedTests {

        @Test
        @DisplayName("Deve gravar o aviso na tabela")
        void shouldSaveTheEvent() {
            processedEventService.markAsProcessed(eventId);

            verify(jdbcTemplate).update(startsWith("INSERT INTO processed_event"), eq(eventId), any());
        }

        @Test
        @DisplayName("Não deve gravar um aviso antigo, sem id")
        void shouldNotSaveAnOldMessageWithoutId() {
            processedEventService.markAsProcessed(null);

            verifyNoInteractions(jdbcTemplate);
        }
    }
}
