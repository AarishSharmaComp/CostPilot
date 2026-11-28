package com.costpilot.auth.controller;

import com.costpilot.auth.config.AuthenticationConfig;
import com.costpilot.auth.dto.LoginRequest;
import com.costpilot.auth.entity.User;
import com.costpilot.auth.repository.UserAuthorizationSnapshot;
import com.costpilot.auth.repository.UserRepository;
import com.costpilot.auth.service.AuthenticationService;
import com.costpilot.auth.service.CostPilotUserDetailsService;
import com.costpilot.auth.service.LoginAttemptRateLimiter;
import com.costpilot.agent.controller.AgentChatController;
import com.costpilot.agent.dto.AgentChatRequest;
import com.costpilot.agent.dto.AgentChatResponse;
import com.costpilot.agent.service.AgentChatService;
import com.costpilot.config.SecurityConfig;
import com.costpilot.aws.controller.AwsAccountController;
import com.costpilot.aws.controller.AwsRegionController;
import com.costpilot.aws.dto.AwsRegionConfigurationResponse;
import com.costpilot.aws.service.AwsAccountService;
import com.costpilot.aws.service.AwsRegionService;
import com.costpilot.controller.HealthController;
import com.costpilot.dashboard.controller.DashboardController;
import com.costpilot.dashboard.dto.DashboardResponse;
import com.costpilot.dashboard.service.DashboardService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockCookie;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {
        AuthController.class,
        HealthController.class,
        AwsAccountController.class,
        AwsRegionController.class,
        AgentChatController.class,
        DashboardController.class
})
@Import({
        SecurityConfig.class,
        AuthenticationConfig.class,
        AuthenticationService.class,
        CostPilotUserDetailsService.class,
        LoginAttemptRateLimiter.class
})
class AuthenticationSecurityMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private AwsAccountService awsAccountService;

    @MockitoBean
    private AwsRegionService awsRegionService;

    @MockitoBean
    private AgentChatService agentChatService;

    @MockitoBean
    private DashboardService dashboardService;

    private final Map<String, User> users = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        users.clear();
        users.put("admin@example.com", user("admin@example.com", true, "ADMIN"));
        users.put("user@example.com", user("user@example.com", true, "USER"));
        users.put("inactive@example.com", user("inactive@example.com", false, "ADMIN"));
        when(userRepository.findAllByEmailIgnoreCase(any(String.class)))
                .thenAnswer(invocation -> {
                    User user = users.get(invocation.getArgument(0));
                    return user == null ? java.util.List.of() : java.util.List.of(user);
                });
        when(userRepository.findAuthorizationSnapshotById(any(UUID.class)))
                .thenAnswer(invocation -> users.values().stream()
                        .filter(user -> user.getId().equals(invocation.getArgument(0)))
                        .findFirst()
                        .map(TestAuthorizationSnapshot::new));
        when(awsAccountService.getAllAccounts()).thenReturn(java.util.List.of());
        when(dashboardService.getDashboard(any(UUID.class))).thenReturn(
                new DashboardResponse(BigDecimal.ZERO, "USD", 0L, BigDecimal.ZERO,
                        BigDecimal.ZERO, java.util.List.of(), java.util.List.of())
        );
    }

    @Test
    void successfulLoginRotatesSessionAndMeReturnsSafeProfile() throws Exception {
        CsrfBootstrap csrf = fetchCsrf(null);
        MockHttpSession preAuthenticationSession = new MockHttpSession();
        String initialSessionId = preAuthenticationSession.getId();
        MvcResult login = postLogin(
                "  ADMIN@EXAMPLE.COM ", "Correct horse battery 42", csrf,
                preAuthenticationSession
        ).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("admin@example.com"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        MockHttpSession authenticatedSession =
                (MockHttpSession) login.getRequest().getSession(false);
        assertNotNull(authenticatedSession);
        assertNotEquals(initialSessionId, authenticatedSession.getId());

        mockMvc.perform(get("/api/auth/me").session(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(users.get("admin@example.com").getId().toString()))
                .andExpect(jsonPath("$.email").value("admin@example.com"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void incorrectUnknownAndInactiveLoginFailuresHaveSameGenericResponse() throws Exception {
        String badPassword = postLogin(
                "admin@example.com", "Wrong horse battery 42", fetchCsrf(null), null
        ).andExpect(status().isUnauthorized()).andReturn()
                .getResponse().getContentAsString();
        String unknownEmail = postLogin(
                "unknown@example.com", "Correct horse battery 42", fetchCsrf(null), null
        ).andExpect(status().isUnauthorized()).andReturn()
                .getResponse().getContentAsString();
        String inactive = postLogin(
                "inactive@example.com", "Correct horse battery 42", fetchCsrf(null), null
        ).andExpect(status().isUnauthorized()).andReturn()
                .getResponse().getContentAsString();

        assertEquals(badPassword, unknownEmail);
        assertEquals(badPassword, inactive);
        assertEquals("Invalid email or password", objectMapper.readTree(badPassword)
                .get("message").asText());
    }

    @Test
    void meRejectsAnonymousRequests() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthorized"));
    }

    @Test
    void logoutInvalidatesServerSession() throws Exception {
        MockHttpSession session = loginAndGetSession();
        CsrfBootstrap csrf = fetchCsrf(session);

        mockMvc.perform(post("/api/auth/logout")
                        .session(session)
                        .cookie(csrf.cookie())
                        .header(csrf.headerName(), csrf.token()))
                .andExpect(status().isNoContent());

        assertTrue(session.isInvalid());
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void disabledUserWithExistingSessionIsImmediatelyLoggedOut() throws Exception {
        MockHttpSession session = loginAndGetSession();
        users.get("admin@example.com").setActive(false);

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthorized"));
        assertTrue(session.isInvalid());
    }

    @Test
    void roleChangeWithExistingSessionTakesEffectOnTheNextRequest() throws Exception {
        MockHttpSession session = loginAndGetSession();
        users.get("admin@example.com").setRole("USER");

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("USER"));
        mockMvc.perform(get("/api/aws/accounts").session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void stateChangingRequestsRequireCsrfToken() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(
                                "admin@example.com", "Correct horse battery 42"
                        ))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/aws/accounts").with(
                        org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .user("admin").roles("ADMIN")
                ))
                .andExpect(status().isForbidden());
    }

    @Test
    void businessApisRejectAnonymousAndNonAdminUsersButAllowAdmin() throws Exception {
        mockMvc.perform(get("/api/aws/accounts"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/aws/accounts")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("user").roles("USER")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/aws/accounts")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
        verify(awsAccountService).getAllAccounts();
    }

    @Test
    void accountScopedDashboardStillRequiresAdminAuthentication() throws Exception {
        String accountId = UUID.randomUUID().toString();

        mockMvc.perform(get("/api/dashboard").param("accountId", accountId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/dashboard")
                        .param("accountId", accountId)
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("user").roles("USER")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard")
                        .param("accountId", accountId)
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        verify(dashboardService).getDashboard(UUID.fromString(accountId));
    }

    @Test
    void regionConfigurationRequiresAdminAndCsrfForChanges() throws Exception {
        UUID accountId = UUID.randomUUID();
        when(awsRegionService.getRegions(accountId)).thenReturn(java.util.List.of(
                new AwsRegionConfigurationResponse("us-east-1", "us-east-1", true)
        ));
        when(awsRegionService.setRegionEnabled(accountId, "us-east-1", false))
                .thenReturn(new AwsRegionConfigurationResponse(
                        "us-east-1", "us-east-1", false
                ));

        mockMvc.perform(get("/api/aws/regions").param("accountId", accountId.toString()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/aws/regions")
                        .param("accountId", accountId.toString())
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("user").roles("USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/aws/regions")
                        .param("accountId", accountId.toString())
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/aws/regions/us-east-1")
                        .param("accountId", accountId.toString())
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/aws/regions/us-east-1")
                        .param("accountId", accountId.toString())
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN"))
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void agentChatRequiresAuthenticationAdminRoleAndCsrf() throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "message", "Summarize the selected account costs",
                "accountId", UUID.randomUUID().toString()
        ));

        mockMvc.perform(post("/api/agent/chat")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/agent/chat")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("user").roles("USER"))
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/agent/chat")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        when(agentChatService.chat(any(AgentChatRequest.class)))
                .thenReturn(new AgentChatResponse("Costs summarized."));
        mockMvc.perform(post("/api/agent/chat")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.user("admin").roles("ADMIN"))
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response").value("Costs summarized."));
        verify(agentChatService).chat(any(AgentChatRequest.class));
    }

    @Test
    void csrfEndpointIsPublicAndReturnsNoCacheToken() throws Exception {
        mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void healthEndpointRemainsPublic() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk());
    }

    private MockHttpSession loginAndGetSession() throws Exception {
        MvcResult result = postLogin(
                "admin@example.com", "Correct horse battery 42", fetchCsrf(null), null
        ).andExpect(status().isOk()).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private org.springframework.test.web.servlet.ResultActions postLogin(
            String email,
            String password,
            CsrfBootstrap csrf,
            MockHttpSession session
    ) throws Exception {
        var builder = post("/api/auth/login")
                .cookie(csrf.cookie())
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "email", email,
                        "password", password
                )));
        if (session != null) {
            builder.session(session);
        }
        return mockMvc.perform(builder);
    }

    private CsrfBootstrap fetchCsrf(MockHttpSession session) throws Exception {
        var request = get("/api/auth/csrf");
        if (session != null) {
            request.session(session);
        }
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(cookie);
        return new CsrfBootstrap(
                new MockCookie(cookie.getName(), cookie.getValue()),
                body.get("headerName").asText(),
                body.get("token").asText()
        );
    }

    private User user(String email, boolean active, String role) {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setPasswordHash(new BCryptPasswordEncoder(4)
                .encode("Correct horse battery 42"));
        user.setFirstName("Test");
        user.setLastName("User");
        user.setRole(role);
        user.setActive(active);
        return user;
    }

    private static final class TestAuthorizationSnapshot
            implements UserAuthorizationSnapshot {

        private final User user;

        private TestAuthorizationSnapshot(User user) {
            this.user = user;
        }

        @Override
        public UUID getId() {
            return user.getId();
        }

        @Override
        public String getEmail() {
            return user.getEmail();
        }

        @Override
        public String getFirstName() {
            return user.getFirstName();
        }

        @Override
        public String getLastName() {
            return user.getLastName();
        }

        @Override
        public String getRole() {
            return user.getRole();
        }

        @Override
        public Boolean getActive() {
            return user.getActive();
        }
    }

    private record CsrfBootstrap(MockCookie cookie, String headerName, String token) {
    }
}
