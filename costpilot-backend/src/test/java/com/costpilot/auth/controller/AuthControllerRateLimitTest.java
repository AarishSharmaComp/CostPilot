package com.costpilot.auth.controller;

import com.costpilot.auth.dto.AuthErrorResponse;
import com.costpilot.auth.dto.LoginRequest;
import com.costpilot.auth.service.AuthenticationService;
import com.costpilot.auth.service.LoginAttemptRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.authentication.logout.LogoutHandler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthControllerRateLimitTest {

    @Test
    void rateLimitedRequestsReceiveSameGenericResponseWithoutAuthenticationCall() {
        AuthenticationService authenticationService = mock(AuthenticationService.class);
        LoginAttemptRateLimiter rateLimiter = mock(LoginAttemptRateLimiter.class);
        AuthController controller = new AuthController(
                authenticationService,
                rateLimiter,
                mock(LogoutHandler.class)
        );
        when(rateLimiter.tryAcquire(anyString(), anyString())).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.10");
        ResponseEntity<?> knownEmail = controller.login(
                new LoginRequest("Known@Example.com", "password 123456"),
                request,
                mock(HttpServletResponse.class)
        );
        MockHttpServletRequest secondRequest = new MockHttpServletRequest();
        secondRequest.setRemoteAddr("192.0.2.10");
        ResponseEntity<?> unknownEmail = controller.login(
                new LoginRequest("unknown@example.com", "password 123456"),
                secondRequest,
                mock(HttpServletResponse.class)
        );

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, knownEmail.getStatusCode());
        assertEquals(knownEmail.getBody(), unknownEmail.getBody());
        assertEquals(new AuthErrorResponse(
                "login_unavailable", "Login temporarily unavailable; try again later"
        ), knownEmail.getBody());
        verify(authenticationService, never()).login(any(), any(), any());
        verify(rateLimiter).tryAcquire(anyString(), eq("known@example.com"));
        verify(rateLimiter).tryAcquire(anyString(), eq("unknown@example.com"));
    }
}
