package com.eventledger.gateway.event;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component("appInfo")
public class GatewayHealthIndicator implements HealthIndicator {

    private final JdbcTemplate jdbcTemplate;

    public GatewayHealthIndicator(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Health health() {
        String dbStatus = "UP";
        try {
            jdbcTemplate.execute("SELECT 1");
        } catch (Exception e) {
            dbStatus = "DOWN";
        }

        Health.Builder builder = dbStatus.equals("UP") ? Health.up() : Health.down();
        return builder
                .withDetail("serviceName", "event-gateway")
                .withDetail("version", "1.0.0")
                .withDetail("databaseStatus", dbStatus)
                .build();
    }
}
