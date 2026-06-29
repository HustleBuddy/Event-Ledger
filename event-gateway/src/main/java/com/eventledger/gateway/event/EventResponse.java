package com.eventledger.gateway.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public class EventResponse {

    private String eventId;
    private String accountId;
    private String type;
    private BigDecimal amount;
    private String currency;
    private Instant eventTimestamp;
    private Map<String, Object> metadata;
    private String status;

    public EventResponse() {}

    public EventResponse(Event event) {
        this.eventId = event.getEventId();
        this.accountId = event.getAccountId();
        this.type = event.getType().name();
        this.amount = event.getAmount();
        this.currency = event.getCurrency();
        this.eventTimestamp = event.getEventTimestamp();
        this.metadata = event.getMetadata();
        this.status = event.getStatus() != null ? event.getStatus().name() : "PROCESSED";
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getAccountId() {
        return accountId;
    }

    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Instant getEventTimestamp() {
        return eventTimestamp;
    }

    public void setEventTimestamp(Instant eventTimestamp) {
        this.eventTimestamp = eventTimestamp;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
