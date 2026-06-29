package com.eventledger.gateway.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
public class GatewayResilienceTest {

    @Autowired
    private AccountServiceClient client;

    @MockBean(name = "accountServiceWebClient")
    private WebClient webClient;

    private WebClient.RequestBodyUriSpec requestBodyUriSpec;
    private WebClient.RequestBodySpec requestBodySpec;
    private WebClient.RequestHeadersSpec requestHeadersSpec;
    private WebClient.ResponseSpec responseSpec;

    @BeforeEach
    public void setupMocks() {
        requestBodyUriSpec = mock(WebClient.RequestBodyUriSpec.class);
        requestBodySpec = mock(WebClient.RequestBodySpec.class);
        requestHeadersSpec = mock(WebClient.RequestHeadersSpec.class);
        responseSpec = mock(WebClient.ResponseSpec.class);

        when(webClient.post()).thenReturn(requestBodyUriSpec);
        when(requestBodyUriSpec.uri(anyString(), any(Object[].class))).thenReturn(requestBodySpec);
        when(requestBodySpec.header(anyString(), anyString())).thenReturn(requestBodySpec);
        when(requestBodySpec.bodyValue(any())).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
    }

    @Test
    public void testSendTransaction_Success() {
        Mono<ResponseEntity<Void>> successResponse = Mono.just(ResponseEntity.<Void>ok().build());
        when(responseSpec.toBodilessEntity()).thenReturn(successResponse);

        TransactionRequest req = new TransactionRequest("tx-1", "CREDIT", new BigDecimal("100.00"), "USD", Instant.now());

        assertDoesNotThrow(() -> client.sendTransaction("acct-1", req));

        verify(requestBodySpec, times(1)).header(eq("X-Trace-Id"), anyString());
    }

    @Test
    public void testSendTransaction_TimeoutAndRetry() {
        // Return a Mono that delays its response by 2 seconds (Timeout limit is 1 second)
        Mono<ResponseEntity<Void>> delayedResponse = (Mono<ResponseEntity<Void>>) (Mono) Mono.just(ResponseEntity.ok().build())
                .delayElement(Duration.ofSeconds(2));
        when(responseSpec.toBodilessEntity()).thenReturn(delayedResponse);

        TransactionRequest req = new TransactionRequest("tx-timeout", "CREDIT", new BigDecimal("100.00"), "USD", Instant.now());

        // Since it times out after 1s, it will trigger the retry aspect (max attempts 3)
        assertThrows(Exception.class, () -> client.sendTransaction("acct-1", req));

        // Verify that webClient.post() was called 3 times (initial + 2 retries) due to retry
        verify(webClient, times(3)).post();
    }
}
