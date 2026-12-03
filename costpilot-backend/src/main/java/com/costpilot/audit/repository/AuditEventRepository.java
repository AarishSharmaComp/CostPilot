package com.costpilot.audit.repository;

import com.costpilot.audit.entity.AuditEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AuditEventRepository extends JpaRepository<AuditEvent, UUID> {

    List<AuditEvent> findByAccountIdOrderByOccurredAtDesc(UUID accountId, Pageable pageable);

    List<AuditEvent> findAllByOrderByOccurredAtDesc(Pageable pageable);
}
