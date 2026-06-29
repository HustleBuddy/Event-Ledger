package com.eventledger.account.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.UUID;

@Component
public class TraceIdFilter extends OncePerRequestFilter {

    private static final String TRACE_ID_HEADER = "X-Trace-Id";
    private static final String MDC_TRACE_ID_KEY = "traceId";

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(TraceIdFilter.class);

    private final io.micrometer.core.instrument.Counter requestCounter;
    private final io.micrometer.core.instrument.Timer requestTimer;

    public TraceIdFilter(io.micrometer.core.instrument.MeterRegistry meterRegistry) {
        this.requestCounter = io.micrometer.core.instrument.Counter.builder("request_count")
                .description("Total HTTP request count")
                .register(meterRegistry);
        this.requestTimer = io.micrometer.core.instrument.Timer.builder("request_latency")
                .description("HTTP request latency")
                .register(meterRegistry);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }

        MDC.put(MDC_TRACE_ID_KEY, traceId);
        MDC.put("method", request.getMethod());
        MDC.put("uri", request.getRequestURI());
        response.setHeader(TRACE_ID_HEADER, traceId);

        requestCounter.increment();
        long start = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long end = System.nanoTime();
            requestTimer.record(end - start, java.util.concurrent.TimeUnit.NANOSECONDS);
            long durationMs = (end - start) / 1_000_000;
            MDC.put("status", String.valueOf(response.getStatus()));
            MDC.put("durationMs", String.valueOf(durationMs));
            logger.info("HTTP {} {} completed with status {} in {} ms",
                    request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs);
            MDC.remove(MDC_TRACE_ID_KEY);
            MDC.remove("method");
            MDC.remove("uri");
            MDC.remove("status");
            MDC.remove("durationMs");
        }
    }
}
