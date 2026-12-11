package com.emmanuelfinance.shared.security.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Deve limitar as chamadas de cada pessoa por minuto")
class RateLimitFilterTest {

    private static final long LIMIT = 3;
    private static final String USER_ID = "8f0c4c1e-6a2b-4d8e-9a51-2b1f0d3c7e10";

    // 12:00:45 em utc: faltam 15 segundos para o minuto virar
    private static final Instant NOW = Instant.parse("2026-12-11T12:00:45Z");
    private static final long MINUTE = NOW.getEpochSecond() / 60;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private RateLimitFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        filter = new RateLimitFilter(redisTemplate, objectMapper, clock, "transaction", LIMIT);

        request = new MockHttpServletRequest("GET", "/transactions");
        request.setServletPath("/transactions");
        request.setRemoteAddr("10.0.0.7");
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(String userId) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(userId).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private void stubCount(long count) {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(count);
    }

    @Nested
    @DisplayName("Cenários dentro e fora do limite")
    class LimitTests {

        @Test
        @DisplayName("Deve deixar passar quando a pessoa está dentro do limite")
        void shouldPassWhenUnderTheLimit() throws Exception {
            stubCount(2);

            filter.doFilter(request, response, chain);

            assertNotNull(chain.getRequest());
            assertEquals(200, response.getStatus());
        }

        @Test
        @DisplayName("Deve deixar passar a chamada que chega exatamente no limite")
        void shouldPassWhenExactlyAtTheLimit() throws Exception {
            stubCount(LIMIT);

            filter.doFilter(request, response, chain);

            assertNotNull(chain.getRequest());
        }

        @Test
        @DisplayName("Deve recusar com 429 e Retry-After quando passa do limite")
        void shouldRefuseWhenOverTheLimit() throws Exception {
            stubCount(LIMIT + 1);

            filter.doFilter(request, response, chain);

            assertNull(chain.getRequest());
            assertEquals(429, response.getStatus());
            assertEquals("15", response.getHeader("Retry-After"));
            assertTrue(response.getContentAsString().contains("\"status\":429"));
            assertTrue(response.getContentAsString().contains("\"path\":\"/transactions\""));
        }
    }

    @Nested
    @DisplayName("Cenários da chave no Redis")
    class KeyTests {

        @Test
        @DisplayName("Deve contar pelo usuário quando há token")
        void shouldCountByUserWhenAuthenticated() throws Exception {
            loginAs(USER_ID);
            stubCount(1);

            filter.doFilter(request, response, chain);

            verify(valueOperations).increment("rate_limit:transaction:user:" + USER_ID + ":" + MINUTE);
        }

        @Test
        @DisplayName("Deve contar pelo IP quando não há token (login)")
        void shouldCountByIpWhenAnonymous() throws Exception {
            stubCount(1);

            filter.doFilter(request, response, chain);

            verify(valueOperations).increment("rate_limit:transaction:ip:10.0.0.7:" + MINUTE);
        }

        @Test
        @DisplayName("Deve pôr o prazo de um minuto só na primeira chamada do minuto")
        void shouldExpireOnlyOnTheFirstCall() throws Exception {
            stubCount(1);
            filter.doFilter(request, response, chain);

            verify(redisTemplate).expire("rate_limit:transaction:ip:10.0.0.7:" + MINUTE, Duration.ofMinutes(1));

            stubCount(2);
            filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

            verify(redisTemplate, times(1)).expire(anyString(), any(Duration.class));
        }
    }

    @Nested
    @DisplayName("Cenários que não contam")
    class SkipTests {

        @Test
        @DisplayName("Não deve contar as chamadas entre serviços (/internal)")
        void shouldSkipInternalCalls() throws Exception {
            request.setServletPath("/internal/transactions/summary/1");

            filter.doFilter(request, response, chain);

            assertNotNull(chain.getRequest());
            verifyNoInteractions(redisTemplate);
        }

        @Test
        @DisplayName("Não deve contar as chamadas do actuator")
        void shouldSkipActuator() throws Exception {
            request.setServletPath("/actuator/health");

            filter.doFilter(request, response, chain);

            assertNotNull(chain.getRequest());
            verifyNoInteractions(redisTemplate);
        }

        @Test
        @DisplayName("Deve deixar passar quando o Redis está fora do ar")
        void shouldPassWhenRedisIsDown() throws Exception {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            when(valueOperations.increment(anyString())).thenThrow(new RedisConnectionFailureException("fora do ar"));

            filter.doFilter(request, response, chain);

            assertNotNull(chain.getRequest());
            assertEquals(200, response.getStatus());
        }
    }
}
