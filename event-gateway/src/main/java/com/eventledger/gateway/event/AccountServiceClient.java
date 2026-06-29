package com.eventledger.gateway.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
public class AccountServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AccountServiceClient.class);
    private final WebClient webClient;

    public AccountServiceClient(WebClient accountServiceWebClient) {
        this.webClient = accountServiceWebClient;
    }

    public void sendTransaction(String accountId, TransactionRequest request) {
        log.info("Forwarding transaction for event {} to Account Service", request.getEventId());
        try {
            webClient.post()
                    .uri("/accounts/{accountId}/transactions", accountId)
                    .bodyValue(request)
                    .retrieve()
                    .toBodilessEntity()
                    .block(); // Synchronous REST call
        } catch (WebClientResponseException e) {
            log.error("Account Service returned error status: {}", e.getStatusCode(), e);
            throw e;
        } catch (WebClientRequestException e) {
            log.error("Failed to connect to Account Service: {}", e.getMessage(), e);
            throw new AccountServiceUnavailableException("Account Service is unreachable", e);
        } catch (Exception e) {
            log.error("Unexpected error calling Account Service", e);
            throw e;
        }
    }
}
