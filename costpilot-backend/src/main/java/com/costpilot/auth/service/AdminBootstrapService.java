package com.costpilot.auth.service;

import com.costpilot.auth.entity.User;
import com.costpilot.auth.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

@Service
public class AdminBootstrapService {

    private static final int MIN_PASSWORD_CHARACTERS = 12;
    private static final int MAX_BCRYPT_BYTES = 72;
    private static final String ADMIN_ROLE = "ADMIN";
    private static final String BOOTSTRAP_LOCK_SQL =
            "SELECT pg_advisory_xact_lock(1129337940, 1)";

    private final EntityManager entityManager;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminBootstrapService(
            EntityManager entityManager,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.entityManager = entityManager;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public void createInitialAdministrator(String emailInput, String password) {
        String email = EmailAddress.normalize(emailInput);
        if (!EmailAddress.isValid(email) || email.length() > 254) {
            throw new IllegalArgumentException("A valid administrator email is required");
        }
        if (password == null
                || password.length() < MIN_PASSWORD_CHARACTERS
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_BYTES) {
            throw new IllegalArgumentException(
                    "Administrator password must be at least 12 characters and no more than 72 UTF-8 bytes"
            );
        }

        // Serialize bootstrap attempts across application processes without changing the schema.
        entityManager.createNativeQuery(BOOTSTRAP_LOCK_SQL).getSingleResult();

        if (userRepository.existsByRoleIgnoreCase(ADMIN_ROLE)) {
            throw new IllegalStateException(
                    "An administrator already exists; bootstrap refused"
            );
        }
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new IllegalStateException(
                    "The requested administrator email is already registered"
            );
        }

        Instant now = Instant.now();
        User admin = new User();
        admin.setEmail(email);
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setRole(ADMIN_ROLE);
        admin.setActive(true);
        admin.setCreatedAt(now);
        admin.setUpdatedAt(now);
        userRepository.save(admin);
    }
}
