package com.emmanuelfinance.shared.security.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;

@Configuration
public class RateLimitConfig {

    @Bean
    public RateLimitFilter rateLimitFilter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${spring.application.name}") String serviceName,
            @Value("${application.rate-limit.requests-per-minute:100}") long requestsPerMinute
    ) {
        return new RateLimitFilter(redisTemplate, objectMapper, Clock.systemDefaultZone(), serviceName, requestsPerMinute);
    }
}
