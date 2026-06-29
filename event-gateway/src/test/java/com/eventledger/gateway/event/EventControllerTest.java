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
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
public class EventControllerTest {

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

    @Test
    public void testCreateEvent_Success() throws Exception {
        EventRequest req = new EventRequest();
        req.setEventId("evt-001");
        req.setAccountId("acct-123");
        req.setType("CREDIT");
        req.setAmount(new BigDecimal("150.00"));
        req.setCurrency("USD");
        req.setEventTimestamp(Instant.parse("2026-05-15T14:02:11Z"));
        req.setMetadata(Collections.singletonMap("source", "mainframe"));

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventId", is("evt-001")))
                .andExpect(jsonPath("$.accountId", is("acct-123")))
                .andExpect(jsonPath("$.type", is("CREDIT")))
                .andExpect(jsonPath("$.amount", is(150.00)))
                .andExpect(jsonPath("$.currency", is("USD")));

        Mockito.verify(accountServiceClient, Mockito.times(1)).sendTransaction(Mockito.eq("acct-123"), Mockito.any());
    }

    @Test
    public void testCreateEvent_ValidationFailure() throws Exception {
        EventRequest req = new EventRequest();
        req.setEventId("evt-001");
        req.setAccountId("acct-123");
        req.setType("CREDIT");
        req.setAmount(new BigDecimal("0.00")); // invalid
        req.setCurrency("USD");
        req.setEventTimestamp(Instant.now());

        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Validation failed")))
                .andExpect(jsonPath("$.details.amount", containsString("amount must be greater than 0")));
    }

    @Test
    public void testCreateEvent_Idempotency() throws Exception {
        EventRequest req = new EventRequest();
        req.setEventId("evt-duplicate");
        req.setAccountId("acct-123");
        req.setType("DEBIT");
        req.setAmount(new BigDecimal("50.00"));
        req.setCurrency("USD");
        req.setEventTimestamp(Instant.parse("2026-05-15T14:02:11Z"));

        // Create first time - returns 201 Created
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Create second time (duplicate eventId) - returns 200 OK
        mockMvc.perform(post("/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId", is("evt-duplicate")));

        // Verify account service client was only called ONCE
        Mockito.verify(accountServiceClient, Mockito.times(1)).sendTransaction(Mockito.eq("acct-123"), Mockito.any());
    }
}
