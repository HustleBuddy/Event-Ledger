package com.eventledger.gateway.event;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI gatewayOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Event Ledger - Gateway API")
                        .description("Public-facing entry point for receiving and querying transaction events")
                        .version("1.0.0"));
    }
}
