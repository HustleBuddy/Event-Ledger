package com.eventledger.account.account;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.LayoutBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public class JsonLogLayout extends LayoutBase<ILoggingEvent> {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private String serviceName = "account-service";

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    @Override
    public String doLayout(ILoggingEvent event) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("timestamp", Instant.ofEpochMilli(event.getTimeStamp()).toString());

        Map<String, String> mdc = event.getMDCPropertyMap();
        String traceId = mdc.get("traceId");
        map.put("traceId", traceId != null ? traceId : "");
        map.put("service", serviceName);
        map.put("level", event.getLevel().toString());
        map.put("message", event.getFormattedMessage());

        if (mdc.containsKey("method")) {
            map.put("method", mdc.get("method"));
        }
        if (mdc.containsKey("uri")) {
            map.put("uri", mdc.get("uri"));
        }
        if (mdc.containsKey("status")) {
            try {
                map.put("status", Integer.parseInt(mdc.get("status")));
            } catch (NumberFormatException e) {
                map.put("status", mdc.get("status"));
            }
        }
        if (mdc.containsKey("durationMs")) {
            try {
                map.put("durationMs", Long.parseLong(mdc.get("durationMs")));
            } catch (NumberFormatException e) {
                map.put("durationMs", mdc.get("durationMs"));
            }
        }

        try {
            return objectMapper.writeValueAsString(map) + "\n";
        } catch (Exception e) {
            return "{\"error\":\"Failed to serialize log event\"}\n";
        }
    }
}
