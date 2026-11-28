package com.costpilot.auth.service;

import com.costpilot.auth.entity.User;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;

public final class CostPilotUserDetails
        implements UserDetails, CredentialsContainer, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final Set<String> ALLOWED_ROLES =
            Set.of("ADMIN", "USER", "READ_ONLY");

    private final java.util.UUID id;
    private final String email;
    private final String firstName;
    private final String lastName;
    private final String role;
    private final boolean enabled;
    private String passwordHash;

    public CostPilotUserDetails(User user) {
        this(user.getId(), user.getEmail(), user.getFirstName(), user.getLastName(),
                user.getRole(), Boolean.TRUE.equals(user.getActive()), user.getPasswordHash());
    }

    public CostPilotUserDetails(
            java.util.UUID id,
            String email,
            String firstName,
            String lastName,
            String role,
            boolean active
    ) {
        this(id, email, firstName, lastName, role, active, null);
    }

    private CostPilotUserDetails(
            java.util.UUID id,
            String email,
            String firstName,
            String lastName,
            String role,
            boolean active,
            String passwordHash
    ) {
        this.id = id;
        this.email = EmailAddress.normalize(email);
        this.firstName = firstName;
        this.lastName = lastName;
        this.role = normalizeRole(role);
        this.enabled = active && ALLOWED_ROLES.contains(this.role);
        this.passwordHash = passwordHash;
    }

    public java.util.UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getRole() {
        return role;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        if (!ALLOWED_ROLES.contains(role)) {
            return Set.of();
        }
        return Set.of(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return getEmail();
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void eraseCredentials() {
        passwordHash = null;
    }

    private static String normalizeRole(String value) {
        if (value == null) {
            return "";
        }
        String role = value.strip().toUpperCase(Locale.ROOT);
        return role.startsWith("ROLE_") ? role.substring("ROLE_".length()) : role;
    }
}
