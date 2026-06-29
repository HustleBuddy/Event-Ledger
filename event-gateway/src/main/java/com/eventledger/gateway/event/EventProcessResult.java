package com.eventledger.gateway.event;

public class EventProcessResult {

    private final Event event;
    private final boolean duplicate;

    public EventProcessResult(Event event, boolean duplicate) {
        this.event = event;
        this.duplicate = duplicate;
    }

    public Event getEvent() {
        return event;
    }

    public boolean isDuplicate() {
        return duplicate;
    }
}
