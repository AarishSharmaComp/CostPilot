package com.costpilot.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Supplies the Jackson 2 mapper used by the AWS pricing/evidence JSON code. */
@Configuration
public class Jackson2Configuration {

    @Bean
    public ObjectMapper costPilotObjectMapper() {
        return new ObjectMapper();
    }
}
