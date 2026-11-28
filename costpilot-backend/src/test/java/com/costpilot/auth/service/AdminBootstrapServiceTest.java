package com.costpilot.auth.service;

import com.costpilot.auth.entity.User;
import com.costpilot.auth.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminBootstrapServiceTest {

    private EntityManager entityManager;
    private Query lockQuery;
    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private AdminBootstrapService service;

    @BeforeEach
    void setUp() {
        entityManager = mock(EntityManager.class);
        lockQuery = mock(Query.class);
        userRepository = mock(UserRepository.class);
        passwordEncoder = new BCryptPasswordEncoder(4);
        when(entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(1129337940, 1)"))
                .thenReturn(lockQuery);
        when(lockQuery.getSingleResult()).thenReturn(null);
        service = new AdminBootstrapService(entityManager, userRepository, passwordEncoder);
    }

    @Test
    void createsLowercaseAdministratorWithBCryptHash() {
        when(userRepository.existsByRoleIgnoreCase("ADMIN")).thenReturn(false);
        when(userRepository.existsByEmailIgnoreCase("admin@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.createInitialAdministrator(" Admin@Example.COM ", "long enough password 42");

        var userCaptor = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertEquals("admin@example.com", saved.getEmail());
        assertEquals("ADMIN", saved.getRole());
        assertTrue(saved.getActive());
        assertTrue(saved.getPasswordHash().startsWith("$2"));
        assertNotEquals("long enough password 42", saved.getPasswordHash());
        assertTrue(passwordEncoder.matches("long enough password 42", saved.getPasswordHash()));
        verify(entityManager).createNativeQuery("SELECT pg_advisory_xact_lock(1129337940, 1)");
    }

    @Test
    void refusesBootstrapWhenAdministratorAlreadyExists() {
        when(userRepository.existsByRoleIgnoreCase("ADMIN")).thenReturn(true);

        assertThrows(IllegalStateException.class,
                () -> service.createInitialAdministrator(
                        "admin@example.com", "long enough password 42"
                ));
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void rejectsWeakPasswordBeforeDatabaseWork() {
        assertThrows(IllegalArgumentException.class,
                () -> service.createInitialAdministrator("admin@example.com", "short"));
        verifyNoInteractions(entityManager, userRepository);
    }
}
