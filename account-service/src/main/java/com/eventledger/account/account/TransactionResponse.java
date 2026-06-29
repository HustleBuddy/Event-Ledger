package com.eventledger.account.account;

import java.math.BigDecimal;
import java.time.Instant;

public class TransactionResponse {

    private String eventId;
    private String type;
    private BigDecimal amount;
    private String currency;
    private Instant eventTimestamp;

    public TransactionResponse() {}

    public TransactionResponse(Transaction transaction) {
        this.eventId = transaction.getEventId();
        this.type = transaction.getType().name();
        this.amount = transaction.getAmount();
        this.currency = transaction.getCurrency();
        this.eventTimestamp = transaction.getEventTimestamp();
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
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
}
