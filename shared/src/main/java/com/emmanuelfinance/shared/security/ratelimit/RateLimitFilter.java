package com.emmanuelfinance.shared.security.ratelimit;

import com.emmanuelfinance.config.exceptions.dto.ErrorResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Recusa com 429 quem faz chamadas demais ao serviço.
 *
 * <p>Regras:
 * <ul>
 *     <li>Cada pessoa tem um limite de chamadas por minuto em cada serviço</li>
 *     <li>Com token, conta pelo usuário; sem token (login e cadastro), conta pelo IP</li>
 *     <li>Chamadas entre serviços ({@code /internal/...}) e o actuator não contam</li>
 *     <li>Com o Redis fora do ar, a chamada passa</li>
 * </ul>
 */
@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final String MESSAGE = "Too many requests. Try again later.";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final String serviceName;
    private final long requestsPerMinute;

    public RateLimitFilter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            String serviceName,
            long requestsPerMinute
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.serviceName = serviceName;
        this.requestsPerMinute = requestsPerMinute;
    }

    /**
     * Diz quais chamadas ficam fora da contagem.
     *
     * @param request a requisição que chegou
     * @return {@code true} para as chamadas entre serviços e as do actuator
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // a chamada entre serviços leva o token da pessoa: se contasse, um só "criar transação"
        // gastaria o limite dela no account, no category e no creditcard ao mesmo tempo
        String path = request.getServletPath();
        return path.startsWith("/internal/") || path.startsWith("/actuator");
    }

    /**
     * Conta a chamada no minuto atual e recusa quem passou do limite.
     *
     * <p>Regras:
     * <ul>
     *     <li>Dentro do limite (ou exatamente nele), a chamada segue para o controller</li>
     *     <li>Acima do limite, responde 429 com o {@code Retry-After} e a chamada não segue</li>
     *     <li>Se o Redis não responder, a chamada segue e o aviso fica no log</li>
     * </ul>
     *
     * @param request a requisição que chegou
     * @param response a resposta, preenchida aqui quando a chamada é recusada
     * @param filterChain o resto da cadeia, chamado quando a chamada pode seguir
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        // o número do minuto entra na chave: cada minuto começa a contagem do zero, e uma chave
        // que ficou sem prazo (se o expire falhar) só vale para aquele minuto, nunca bloqueia para sempre
        long epochSecond = clock.instant().getEpochSecond();
        long minute = epochSecond / WINDOW.toSeconds();
        String key = "rate_limit:" + serviceName + ":" + caller(request) + ":" + minute;

        Long count;
        try {
            // o incr do redis é atômico: duas chamadas juntas nunca leem o mesmo número
            count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1) {
                redisTemplate.expire(key, WINDOW);
            }
        } catch (DataAccessException e) {
            // o limite é uma proteção a mais: sem o redis, o serviço segue funcionando e o aviso fica no log
            log.warn("Limite de chamadas desligado: o Redis não respondeu ({})", e.getMessage());
            filterChain.doFilter(request, response);
            return;
        }

        if (count != null && count > requestsPerMinute) {
            // o cliente espera só o que falta para o minuto virar
            long retryAfter = WINDOW.toSeconds() - (epochSecond % WINDOW.toSeconds());
            log.info("Chamadas demais de {} em {}: {} no minuto", caller(request), serviceName, count);
            writeTooManyRequests(request, response, retryAfter);
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Descobre quem está chamando.
     *
     * @param request a requisição que chegou
     * @return {@code user:<id>} quando há token, ou {@code ip:<endereço>} quando não há (login e cadastro)
     */
    private String caller(HttpServletRequest request) {
        // o filtro roda depois do spring security, então o token já foi lido
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            return "user:" + jwt.getSubject();
        }
        return "ip:" + request.getRemoteAddr();
    }

    /**
     * Escreve a resposta 429 no mesmo formato de erro dos outros endpoints.
     *
     * @param request a requisição recusada, para o {@code path} do erro
     * @param response a resposta a preencher
     * @param retryAfter os segundos até o minuto virar e a contagem recomeçar
     */
    private void writeTooManyRequests(
            HttpServletRequest request,
            HttpServletResponse response,
            long retryAfter
    ) throws IOException {
        HttpStatus status = HttpStatus.TOO_MANY_REQUESTS;
        ErrorResponseDTO body = new ErrorResponseDTO(
                LocalDateTime.now(clock),
                status.value(),
                status.getReasonPhrase(),
                MESSAGE,
                request.getRequestURI()
        );

        response.setStatus(status.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), body);
    }
}
