package com.costpilot.auth.config;

import com.costpilot.auth.service.AdminBootstrapService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.web.server.context.ConfigurableWebServerApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminBootstrapRunnerTest {

    @Test
    void refusesWebApplicationContextBeforeBootstrap() {
        AdminBootstrapService bootstrapService = mock(AdminBootstrapService.class);
        ConfigurableWebServerApplicationContext webContext =
                mock(ConfigurableWebServerApplicationContext.class);

        assertThrows(IllegalStateException.class, () -> new AdminBootstrapRunner(
                bootstrapService,
                webContext,
                "admin@example.com",
                "long enough password 42"
        ));
        verifyNoInteractions(bootstrapService);
    }

    @Test
    void runsAndClosesNonWebContextAfterSuccessfulBootstrap() throws Exception {
        AdminBootstrapService bootstrapService = mock(AdminBootstrapService.class);
        GenericApplicationContext context = new GenericApplicationContext();
        context.refresh();

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                bootstrapService,
                context,
                "admin@example.com",
                "long enough password 42"
        );
        runner.run(mock(ApplicationArguments.class));

        verify(bootstrapService).createInitialAdministrator(
                "admin@example.com", "long enough password 42"
        );
        assertFalse(context.isActive());
    }
}
