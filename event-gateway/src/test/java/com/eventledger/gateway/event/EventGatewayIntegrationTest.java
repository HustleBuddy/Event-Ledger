package com.eventledger.gateway.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Integration tests for bonus features:
 * - Trace ID propagation
 * - Rate limiting
 * - Prometheus endpoint
 * - Async recovery (PENDING status)
 * - Duplicate handling
 * - Out-of-order event listing
 */
@SpringBootTest(properties = {
        "management.endpoints.web.exposure.include=health,metrics,prometheus",
        "management.endpoint.prometheus.enabled=true",
        "management.prometheus.metrics.export.enabled=true",
        "management.defaults.metrics.export.enabled=true",
        "gateway.ratelimit.requests-per-second=100"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
public class EventGatewayIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EventRepository eventRepository;

    @MockBean
    private AccountServiceClient accountServiceClient;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());

    @BeforeEach
    public void cleanup() {
        eventRepository.deleteAll();
    }

    // --- Trace ID Propagation Tests ---

    @Test
    public void testTraceIdHeader_GeneratedWhenMissing() throws Exception {
        EventRequest req = createValidRequest("evt-trace-1", "acct-1", "CREDIT", "100.00");

        MvcResult result = mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();

        String traceId = result.getResponse().getHeader("X-Trace-Id");
        assertNotNull(traceId, "X-Trace-Id header should be generated when not provided");
        assertFalse(traceId.isBlank(), "X-Trace-Id should not be blank");
    }

    @Test
    public void testTraceIdHeader_ProvidedByClient() throws Exception {
        EventRequest req = createValidRequest("evt-trace-2", "acct-1", "CREDIT", "100.00");
        String clientTraceId = "custom-trace-id-12345";

        MvcResult result = mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trace-Id", clientTraceId)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();

        String returnedTraceId = result.getResponse().getHeader("X-Trace-Id");
        assertEquals(clientTraceId, returnedTraceId, "Should echo back the client-provided trace ID");
    }

    // --- Async Recovery Tests (PENDING status when Account Service fails) ---

    @Test
    public void testAsyncFallback_EventSavedAsPending() throws Exception {
        // Simulate Account Service failure
        Mockito.doThrow(new AccountServiceUnavailableException("Account Service is unreachable", new RuntimeException()))
                .when(accountServiceClient).sendTransaction(any(), any());

        EventRequest req = createValidRequest("evt-pending-1", "acct-1", "CREDIT", "200.00");

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId", is("evt-pending-1")))
                .andExpect(jsonPath("$.status", is("PENDING")));

        // Verify event is saved in database with PENDING status
        Event saved = eventRepository.findById("evt-pending-1").orElse(null);
        assertNotNull(saved);
        assertEquals(EventStatus.PENDING, saved.getStatus());
    }

    @Test
    public void testAsyncFallback_EventProcessedWhenServiceAvailable() throws Exception {
        // Account Service is available
        Mockito.doNothing().when(accountServiceClient).sendTransaction(any(), any());

        EventRequest req = createValidRequest("evt-processed-1", "acct-1", "CREDIT", "100.00");

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("PROCESSED")));

        Event saved = eventRepository.findById("evt-processed-1").orElse(null);
        assertNotNull(saved);
        assertEquals(EventStatus.PROCESSED, saved.getStatus());
    }

    // --- Duplicate Handling Tests ---

    @Test
    public void testDuplicateEvent_Returns200WithOriginalData() throws Exception {
        EventRequest req = createValidRequest("evt-dup-1", "acct-1", "DEBIT", "50.00");

        // First submission
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Second submission (duplicate)
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId", is("evt-dup-1")));

        // Verify only 1 event in database
        assertEquals(1, eventRepository.count());
        // Verify sendTransaction was called only once
        Mockito.verify(accountServiceClient, Mockito.times(1))
                .sendTransaction(eq("acct-1"), any());
    }

    // --- Out-of-Order Event Listing Tests ---

    @Test
    public void testEventListing_ChronologicalOrder() throws Exception {
        EventRequest evt1 = createValidRequest("evt-order-1", "acct-order", "CREDIT", "100.00");
        evt1.setEventTimestamp(Instant.parse("2026-05-15T14:00:00Z"));

        EventRequest evt2 = createValidRequest("evt-order-2", "acct-order", "DEBIT", "30.00");
        evt2.setEventTimestamp(Instant.parse("2026-05-15T14:10:00Z"));

        EventRequest evt3 = createValidRequest("evt-order-3", "acct-order", "CREDIT", "50.00");
        evt3.setEventTimestamp(Instant.parse("2026-05-15T14:05:00Z")); // Out of order!

        // Submit in order: evt1, evt2, evt3 (evt3 has an earlier timestamp than evt2)
        mockMvc.perform(post("/events").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(evt1))).andExpect(status().isCreated());
        mockMvc.perform(post("/events").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(evt2))).andExpect(status().isCreated());
        mockMvc.perform(post("/events").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(evt3))).andExpect(status().isCreated());

        // List events — should be in chronological order by eventTimestamp
        mockMvc.perform(get("/events").param("account", "acct-order"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].eventId", is("evt-order-1")))
                .andExpect(jsonPath("$[1].eventId", is("evt-order-3")))  // Earlier timestamp
                .andExpect(jsonPath("$[2].eventId", is("evt-order-2")));
    }

    // --- Prometheus Endpoint Test ---

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    @Test
    public void testPrometheusEndpoint_Accessible() throws Exception {
        String[] meterRegistryBeans = applicationContext.getBeanNamesForType(io.micrometer.core.instrument.MeterRegistry.class);
        System.out.println("METER REGISTRY BEANS IN TEST: " + java.util.Arrays.toString(meterRegistryBeans));
        for (String name : meterRegistryBeans) {
            System.out.println("MeterRegistry bean: " + name + " class: " + applicationContext.getBean(name).getClass().getName());
        }

        MvcResult actuatorResult = mockMvc.perform(get("/actuator"))
                .andExpect(status().isOk())
                .andReturn();
        System.out.println("ACTUATOR ENDPOINTS IN TEST: " + actuatorResult.getResponse().getContentAsString());

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("jvm_")));
    }

    @Test
    public void testPrometheusEndpoint_ContainsCustomMetrics() throws Exception {
        // Submit an event first to generate metrics
        EventRequest req = createValidRequest("evt-prom-1", "acct-prom", "CREDIT", "100.00");
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Check prometheus endpoint for custom metrics
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("processed_events_total")))
                .andExpect(content().string(containsString("event_processing_duration_seconds")))
                .andExpect(content().string(containsString("request_count")));
    }

    // --- Rate Limiting Tests ---

    @Test
    public void testRateLimiting_ReturnsHealthCheckWithinLimit() throws Exception {
        // A single health check should always succeed within rate limits
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk());
    }

    // --- GET Endpoints Work When Account Service Is Down ---

    @Test
    public void testGetEventById_WorksIndependently() throws Exception {
        // Submit an event first
        EventRequest req = createValidRequest("evt-get-1", "acct-get", "CREDIT", "100.00");
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Now simulate Account Service being down
        Mockito.doThrow(new AccountServiceUnavailableException("down", new RuntimeException()))
                .when(accountServiceClient).sendTransaction(any(), any());

        // GET should still work — it only uses local database
        mockMvc.perform(get("/events/evt-get-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId", is("evt-get-1")));
    }

    @Test
    public void testGetEventsByAccount_WorksIndependently() throws Exception {
        EventRequest req = createValidRequest("evt-list-1", "acct-list", "CREDIT", "100.00");
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // GET list should still work
        mockMvc.perform(get("/events").param("account", "acct-list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));
    }

    // --- Validation Tests ---

    @Test
    public void testValidation_MissingFields() throws Exception {
        EventRequest req = new EventRequest();
        // All fields null

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());
    }

    @Test
    public void testValidation_InvalidType() throws Exception {
        EventRequest req = createValidRequest("evt-val-1", "acct-1", "INVALID", "100.00");

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());
    }

    @Test
    public void testValidation_NegativeAmount() throws Exception {
        EventRequest req = createValidRequest("evt-val-2", "acct-1", "CREDIT", "-10.00");

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());
    }

    // --- Helper Methods ---

    private EventRequest createValidRequest(String eventId, String accountId, String type, String amount) {
        EventRequest req = new EventRequest();
        req.setEventId(eventId);
        req.setAccountId(accountId);
        req.setType(type);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("USD");
        req.setEventTimestamp(Instant.parse("2026-05-15T14:02:11Z"));
        req.setMetadata(Collections.singletonMap("source", "integration-test"));
        return req;
    }
}
