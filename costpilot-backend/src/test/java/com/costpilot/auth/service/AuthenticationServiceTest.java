package com.costpilot.auth.service;

import com.costpilot.auth.dto.LoginRequest;
import com.costpilot.auth.entity.User;
import com.costpilot.auth.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthenticationServiceTest {

    private UserRepository userRepository;
    private SecurityContextRepository securityContextRepository;
    private SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private CsrfTokenRepository csrfTokenRepository;
    private AuthenticationService authenticationService;
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        securityContextRepository = mock(SecurityContextRepository.class);
        sessionAuthenticationStrategy = mock(SessionAuthenticationStrategy.class);
        csrfTokenRepository = mock(CsrfTokenRepository.class);
        passwordEncoder = new BCryptPasswordEncoder(4);

        UserDetailsService userDetailsService =
                new CostPilotUserDetailsService(userRepository);
        DaoAuthenticationProvider provider =
                new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        AuthenticationManager authenticationManager = new ProviderManager(provider);

        authenticationService = new AuthenticationService(
                authenticationManager,
                securityContextRepository,
                sessionAuthenticationStrategy,
                csrfTokenRepository
        );
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void correctPasswordAuthenticatesNormalizedEmailAndSavesSessionContext() {
        User user = user("admin@example.com", "Correct horse battery 42", true, "ADMIN");
        when(userRepository.findAllByEmailIgnoreCase("admin@example.com"))
                .thenReturn(java.util.List.of(user));
        MockHttpServletRequest request = new MockHttpServletRequest();
        HttpServletResponse response = new MockHttpServletResponse();

        var profile = authenticationService.login(
                new LoginRequest("  ADMIN@EXAMPLE.COM ", "Correct horse battery 42"),
                request,
                response
        );

        assertEquals(user.getId(), profile.id());
        assertEquals("admin@example.com", profile.email());
        assertEquals("ADMIN", profile.role());
        verify(userRepository).findAllByEmailIgnoreCase("admin@example.com");
        verify(sessionAuthenticationStrategy).onAuthentication(
                any(Authentication.class), any(HttpServletRequest.class),
                any(HttpServletResponse.class)
        );
        var contextCaptor = forClass(SecurityContext.class);
        verify(securityContextRepository).saveContext(
                contextCaptor.capture(), any(HttpServletRequest.class),
                any(HttpServletResponse.class)
        );
        CostPilotUserDetails principal = (CostPilotUserDetails) contextCaptor.getValue()
                .getAuthentication().getPrincipal();
        assertNull(principal.getPassword(), "the session principal must not retain the password hash");
        verify(csrfTokenRepository).saveToken(
                isNull(), any(HttpServletRequest.class), any(HttpServletResponse.class)
        );
    }

    @Test
    void incorrectPasswordFailsAuthentication() {
        when(userRepository.findAllByEmailIgnoreCase("admin@example.com"))
                .thenReturn(java.util.List.of(user(
                        "admin@example.com", "correct password 42", true, "ADMIN"
                )));

        assertThrows(AuthenticationException.class, () -> authenticationService.login(
                new LoginRequest("admin@example.com", "wrong password 42"),
                new MockHttpServletRequest(),
                new MockHttpServletResponse()
        ));
        verify(securityContextRepository, never()).saveContext(any(), any(), any());
    }

    @Test
    void unknownEmailFailsAuthentication() {
        when(userRepository.findAllByEmailIgnoreCase("missing@example.com"))
                .thenReturn(java.util.List.of());

        assertThrows(AuthenticationException.class, () -> authenticationService.login(
                new LoginRequest("missing@example.com", "some password 42"),
                new MockHttpServletRequest(),
                new MockHttpServletResponse()
        ));
    }

    @Test
    void duplicateCaseInsensitiveEmailsFailClosed() {
        when(userRepository.findAllByEmailIgnoreCase("admin@example.com"))
                .thenReturn(java.util.List.of(
                        user("admin@example.com", "correct password 42", true, "ADMIN"),
                        user("ADMIN@example.com", "correct password 42", true, "ADMIN")
                ));

        assertThrows(AuthenticationException.class, () -> authenticationService.login(
                new LoginRequest("admin@example.com", "correct password 42"),
                new MockHttpServletRequest(),
                new MockHttpServletResponse()
        ));
        verify(securityContextRepository, never()).saveContext(any(), any(), any());
    }

    @Test
    void inactiveUserFailsAuthentication() {
        when(userRepository.findAllByEmailIgnoreCase("inactive@example.com"))
                .thenReturn(java.util.List.of(user(
                        "inactive@example.com", "correct password 42", false, "ADMIN"
                )));

        assertThrows(AuthenticationException.class, () -> authenticationService.login(
                new LoginRequest("inactive@example.com", "correct password 42"),
                new MockHttpServletRequest(),
                new MockHttpServletResponse()
        ));
        verify(securityContextRepository, never()).saveContext(any(), any(), any());
    }

    private User user(String email, String rawPassword, boolean active, String role) {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setFirstName("Test");
        user.setLastName("User");
        user.setRole(role);
        user.setActive(active);
        return user;
    }
}
