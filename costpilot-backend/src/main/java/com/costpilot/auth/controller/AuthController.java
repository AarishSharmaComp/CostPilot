package com.costpilot.auth.controller;

import com.costpilot.auth.dto.AuthErrorResponse;
import com.costpilot.auth.dto.CsrfTokenResponse;
import com.costpilot.auth.dto.LoginRequest;
import com.costpilot.auth.dto.UserProfileResponse;
import com.costpilot.auth.service.AuthenticationService;
import com.costpilot.auth.service.LoginAttemptRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthenticationService authenticationService;
    private final LoginAttemptRateLimiter loginAttemptRateLimiter;
    private final LogoutHandler logoutHandler;

    public AuthController(
            AuthenticationService authenticationService,
            LoginAttemptRateLimiter loginAttemptRateLimiter,
            LogoutHandler logoutHandler
    ) {
        this.authenticationService = authenticationService;
        this.loginAttemptRateLimiter = loginAttemptRateLimiter;
        this.logoutHandler = logoutHandler;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody LoginRequest requestBody,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        LoginAttemptRateLimiter.Attempt attempt = loginAttemptRateLimiter.tryAcquire(
                request.getRemoteAddr(), requestBody.email()
        );
        if (attempt == null) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(new AuthErrorResponse(
                            "login_unavailable",
                            "Login temporarily unavailable; try again later"
                    ));
        }

        try (attempt) {
            try {
                UserProfileResponse profile = authenticationService.login(
                        requestBody,
                        request,
                        response
                );
                attempt.recordSuccess();
                return ResponseEntity.ok(profile);
            } catch (AuthenticationException exception) {
                attempt.recordFailure();
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(new AuthErrorResponse(
                                "invalid_credentials",
                                "Invalid email or password"
                        ));
            }
        }
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<AuthErrorResponse> invalidLoginRequest(Exception exception) {
        return ResponseEntity.badRequest().body(new AuthErrorResponse(
                "invalid_request",
                "A valid email and password are required"
        ));
    }

    @GetMapping("/me")
    public UserProfileResponse me(Authentication authentication) {
        return authenticationService.currentProfile(authentication);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        logoutHandler.logout(request, response, authentication);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/csrf")
    public ResponseEntity<CsrfTokenResponse> csrf(CsrfToken csrfToken) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CsrfTokenResponse(
                        csrfToken.getHeaderName(),
                        csrfToken.getToken()
                ));
    }
}
