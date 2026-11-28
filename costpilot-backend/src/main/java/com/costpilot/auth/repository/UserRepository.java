package com.costpilot.auth.repository;

import com.costpilot.auth.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    List<User> findAllByEmailIgnoreCase(String email);

    boolean existsByEmail(String email);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRoleIgnoreCase(String role);

    @Query("""
            select u.id as id, u.email as email, u.firstName as firstName,
                   u.lastName as lastName, u.role as role, u.active as active
            from User u
            where u.id = :userId
            """)
    Optional<UserAuthorizationSnapshot> findAuthorizationSnapshotById(
            @Param("userId") UUID userId
    );
}
