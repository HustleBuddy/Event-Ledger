package com.eventledger.gateway.event;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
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

    public AccountServiceClient(WebClient accountServiceWebClient) {
        this.webClient = accountServiceWebClient;
    }

    @Retry(name = "accountServiceRetry")
    @CircuitBreaker(name = "accountServiceCircuitBreaker")
    public void sendTransaction(String accountId, TransactionRequest request) {
        log.info("Forwarding transaction for event {} to Account Service with timeout/retry/cb", request.getEventId());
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
            throw e;
        } catch (WebClientRequestException e) {
            log.error("Failed to connect to Account Service: {}", e.getMessage(), e);
            throw new AccountServiceUnavailableException("Account Service is unreachable", e);
        } catch (Exception e) {
            log.error("Unexpected or timeout error calling Account Service", e);
            if (e instanceof java.util.concurrent.TimeoutException ||
                    e.getCause() instanceof java.util.concurrent.TimeoutException ||
                    (e.getMessage() != null && e.getMessage().contains("Timeout"))) {
                throw new AccountServiceUnavailableException("Account Service call timed out", e);
            }
            throw e;
        }
    }
}
