package com.eventledger.gateway.event;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.LayoutBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public class JsonLogLayout extends LayoutBase<ILoggingEvent> {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private String serviceName = "event-gateway";

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    @Override
    public String doLayout(ILoggingEvent event) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("timestamp", Instant.ofEpochMilli(event.getTimeStamp()).toString());

        String traceId = event.getMDCPropertyMap().get("traceId");
        map.put("traceId", traceId != null ? traceId : "");
        map.put("service", serviceName);
        map.put("level", event.getLevel().toString());
        map.put("message", event.getFormattedMessage());

        try {
            return objectMapper.writeValueAsString(map) + "\n";
        } catch (Exception e) {
            return "{\"error\":\"Failed to serialize log log event\"}\n";
        }
    }
}
