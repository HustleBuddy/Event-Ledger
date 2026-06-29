package com.eventledger.gateway.event;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import java.time.Duration;

@Component
public class AccountServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AccountServiceClient.class);
    private final WebClient webClient;
    private final Counter accountServiceCallsCounter;
    private final Counter accountServiceFailuresCounter;

    public AccountServiceClient(WebClient accountServiceWebClient, MeterRegistry meterRegistry) {
        this.webClient = accountServiceWebClient;
        this.accountServiceCallsCounter = Counter.builder("account_service_calls_total")
                .description("Total number of calls made to the Account Service")
                .register(meterRegistry);
        this.accountServiceFailuresCounter = Counter.builder("account_service_failures_total")
                .description("Total number of failed calls to the Account Service")
                .register(meterRegistry);
    }

    @Retry(name = "accountServiceRetry")
    @CircuitBreaker(name = "accountServiceCircuitBreaker")
    public void sendTransaction(String accountId, TransactionRequest request) {
        log.info("Forwarding transaction for event {} to Account Service with timeout/retry/cb", request.getEventId());
        accountServiceCallsCounter.increment();
        try {
            String traceId = org.slf4j.MDC.get("traceId");
            if (traceId == null) {
                traceId = java.util.UUID.randomUUID().toString().replace("-", "");
            }

            webClient.post()
                    .uri("/accounts/{accountId}/transactions", accountId)
                    .header("X-Trace-Id", traceId)
                    .bodyValue(request)
                    .retrieve()
                    .toBodilessEntity()
                    .timeout(Duration.ofSeconds(1)) // 1-second timeout
                    .block(); // Synchronous REST call
        } catch (WebClientResponseException e) {
            log.error("Account Service returned error status: {}", e.getStatusCode(), e);
            accountServiceFailuresCounter.increment();
            throw e;
        } catch (WebClientRequestException e) {
            log.error("Failed to connect to Account Service: {}", e.getMessage(), e);
            accountServiceFailuresCounter.increment();
            throw new AccountServiceUnavailableException("Account Service is unreachable", e);
        } catch (Exception e) {
            log.error("Unexpected or timeout error calling Account Service", e);
            accountServiceFailuresCounter.increment();
            if (e instanceof java.util.concurrent.TimeoutException ||
                    e.getCause() instanceof java.util.concurrent.TimeoutException ||
                    (e.getMessage() != null && e.getMessage().contains("Timeout"))) {
                throw new AccountServiceUnavailableException("Account Service call timed out", e);
            }
            throw e;
        }
    }
}
