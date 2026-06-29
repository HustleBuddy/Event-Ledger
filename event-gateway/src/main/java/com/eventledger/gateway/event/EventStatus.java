package com.eventledger.gateway.event;

/**
 * Represents the processing status of an event in the Gateway.
 * Used for the async fallback queue when the Account Service is unavailable.
 */
public enum EventStatus {
    /** Event was successfully forwarded to the Account Service. */
    PROCESSED,
    /** Event was saved locally but the Account Service call failed. Awaiting retry. */
    PENDING,
    /** Event exhausted all retry attempts and could not be forwarded. */
    FAILED
}
