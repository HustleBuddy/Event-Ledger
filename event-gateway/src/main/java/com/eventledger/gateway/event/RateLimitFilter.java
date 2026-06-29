package com.eventledger.gateway.event;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Per-client-IP rate limiting filter using Bucket4j token bucket algorithm.
 * Returns HTTP 429 (Too Many Requests) when a client exceeds the configured rate.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1) // Run after TraceIdFilter so traceId is available in MDC
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private final Map<String, Bucket> bucketCache = new ConcurrentHashMap<>();
    private final Counter rateLimitedCounter;
    private final int requestsPerSecond;

    public RateLimitFilter(MeterRegistry meterRegistry,
                           @Value("${gateway.ratelimit.requests-per-second:50}") int requestsPerSecond) {
        this.requestsPerSecond = requestsPerSecond;
        this.rateLimitedCounter = Counter.builder("rate_limited_requests_total")
                .description("Total number of requests rejected due to rate limiting")
                .register(meterRegistry);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientIp = getClientIp(request);
        Bucket bucket = bucketCache.computeIfAbsent(clientIp, this::createBucket);

        if (bucket.tryConsume(1)) {
            filterChain.doFilter(request, response);
        } else {
            rateLimitedCounter.increment();
            log.warn("Rate limit exceeded for client IP: {}, method={}, uri={}",
                    clientIp, request.getMethod(), request.getRequestURI());

            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);

            Map<String, Object> errorBody = Map.of(
                    "timestamp", Instant.now().toString(),
                    "status", 429,
                    "error", "Too Many Requests",
                    "message", "Rate limit exceeded. Please retry after a short delay.",
                    "path", request.getRequestURI(),
                    "traceId", MDC.get("traceId") != null ? MDC.get("traceId") : ""
            );
            response.getWriter().write(objectMapper.writeValueAsString(errorBody));
        }
    }

    private Bucket createBucket(String key) {
        return Bucket.builder()
                .addLimit(Bandwidth.simple(requestsPerSecond, Duration.ofSeconds(1)))
                .build();
    }

    private String getClientIp(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            return xForwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
