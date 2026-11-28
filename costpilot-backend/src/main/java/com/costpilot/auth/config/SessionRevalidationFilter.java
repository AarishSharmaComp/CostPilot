package com.costpilot.auth.config;

import com.costpilot.auth.repository.UserAuthorizationSnapshot;
import com.costpilot.auth.repository.UserRepository;
import com.costpilot.auth.service.CostPilotUserDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.dao.DataAccessException;

import java.io.IOException;
import java.util.Optional;

/** Revalidates active status and global role before protected request authorization. */
public final class SessionRevalidationFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;
    private final SecurityContextRepository securityContextRepository;
    private final LogoutHandler logoutHandler;

    public SessionRevalidationFilter(
            UserRepository userRepository,
            SecurityContextRepository securityContextRepository,
            LogoutHandler logoutHandler
    ) {
        this.userRepository = userRepository;
        this.securityContextRepository = securityContextRepository;
        this.logoutHandler = logoutHandler;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CostPilotUserDetails currentUser)) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            Optional<UserAuthorizationSnapshot> storedState =
                    userRepository.findAuthorizationSnapshotById(currentUser.getId());
            if (storedState.isEmpty()) {
                rejectSession(request, response, authentication);
                return;
            }

            UserAuthorizationSnapshot state = storedState.get();
            CostPilotUserDetails refreshedUser = new CostPilotUserDetails(
                    state.getId(),
                    state.getEmail(),
                    state.getFirstName(),
                    state.getLastName(),
                    state.getRole(),
                    Boolean.TRUE.equals(state.getActive())
            );
            if (!refreshedUser.isEnabled()) {
                rejectSession(request, response, authentication);
                return;
            }

            UsernamePasswordAuthenticationToken refreshedAuthentication =
                    UsernamePasswordAuthenticationToken.authenticated(
                            refreshedUser,
                            null,
                            refreshedUser.getAuthorities()
                    );
            refreshedAuthentication.setDetails(authentication.getDetails());
            SecurityContext context = SecurityContextHolder.getContext();
            context.setAuthentication(refreshedAuthentication);
            securityContextRepository.saveContext(context, request, response);
        } catch (DataAccessException exception) {
            writeError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "authentication_unavailable", "Authentication is temporarily unavailable");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void rejectSession(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication
    ) throws IOException {
        logoutHandler.logout(request, response, authentication);
        writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                "unauthorized", "Authentication required");
    }

    private static void writeError(
            HttpServletResponse response,
            int status,
            String code,
            String message
    ) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(
                "{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}"
        );
    }
}
