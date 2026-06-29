package com.eventledger.account.account;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component("appInfo")
public class AccountHealthIndicator implements HealthIndicator {

    private final JdbcTemplate jdbcTemplate;

    public AccountHealthIndicator(JdbcTemplate jdbcTemplate) {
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
                .withDetail("serviceName", "account-service")
                .withDetail("version", "1.0.0")
                .withDetail("databaseStatus", dbStatus)
                .build();
    }
}
