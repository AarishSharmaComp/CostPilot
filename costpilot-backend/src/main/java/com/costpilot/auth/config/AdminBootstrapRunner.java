package com.costpilot.auth.config;

import com.costpilot.auth.service.AdminBootstrapService;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        prefix = "costpilot.bootstrap-admin",
        name = "enabled",
        havingValue = "true"
)
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final AdminBootstrapService bootstrapService;
    private final ConfigurableApplicationContext applicationContext;
    private final String email;
    private final String password;

    public AdminBootstrapRunner(
            AdminBootstrapService bootstrapService,
            ConfigurableApplicationContext applicationContext,
            @Value("${costpilot.bootstrap-admin.email:}") String email,
            @Value("${costpilot.bootstrap-admin.password:}") String password
    ) {
        if (applicationContext instanceof WebServerApplicationContext) {
            throw new IllegalStateException(
                    "Administrator bootstrap must run with --spring.main.web-application-type=none"
            );
        }
        this.bootstrapService = bootstrapService;
        this.applicationContext = applicationContext;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (email.isBlank() || password.isBlank()) {
                throw new IllegalArgumentException(
                        "Bootstrap administrator email and password must be provided through environment variables"
                );
            }
            bootstrapService.createInitialAdministrator(email, password);
            logger.info("Initial administrator bootstrap completed");
        } finally {
            // Run with web-application-type=none; close immediately so the bootstrap process exits.
            applicationContext.close();
        }
    }
}
