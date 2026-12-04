package com.emmanuelfinance.shared.kafka;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ProcessedEventService {

    private static final String COUNT_EVENT = "SELECT COUNT(*) FROM processed_event WHERE event_id = ?";
    private static final String INSERT_EVENT = "INSERT INTO processed_event (event_id, processed_at) VALUES (?, ?)";

    private final JdbcTemplate jdbcTemplate;

    /**
     * Pergunta se um aviso do Kafka já foi tratado antes.
     *
     * <p>Como usar: chame antes de processar o aviso. Se devolver verdadeiro, ignore o aviso. Se devolver falso,
     * processe e chame {@link #markAsProcessed(UUID)} na mesma transação.
     *
     * @param eventId identificador do aviso
     *
     * @return verdadeiro quando o aviso já foi tratado; falso quando é novo (ou antigo, enviado sem id)
     */
    public boolean alreadyProcessed(UUID eventId) {
        // aviso antigo, enviado antes de existir o id: não dá para saber se repetiu, então conta como novo
        if (eventId == null) {
            return false;
        }

        Integer total = jdbcTemplate.queryForObject(COUNT_EVENT, Integer.class, eventId);
        return total != null && total > 0;
    }

    /**
     * Anota que um aviso do Kafka foi tratado, para ele não ser tratado de novo.
     *
     * <p>Regras:
     * <ul>
     *     <li>Roda dentro da transação da mudança: se algo der errado, a mudança e a anotação voltam juntas
     *     e o aviso pode ser tentado outra vez</li>
     *     <li>Se duas entregas do mesmo aviso chegarem ao mesmo tempo, a chave primária deixa só uma gravar
     *     e a outra falha e é refeita</li>
     *     <li>Aviso antigo, sem id, não é anotado</li>
     * </ul>
     *
     * @param eventId identificador do aviso
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markAsProcessed(UUID eventId) {
        if (eventId == null) {
            return;
        }

        jdbcTemplate.update(INSERT_EVENT, eventId, Timestamp.valueOf(LocalDateTime.now()));
    }
}
