package com.costpilot.audit.dto;

import java.time.Instant;
import java.util.UUID;

public record AuditEventResponse(
        UUID id,
        UUID accountId,
        String accountName,
        String actor,
        String action,
        String result,
        String summary,
        String resourceId,
        String resourceName,
        String regionCode,
        UUID recommendationId,
        UUID resizeActionId,
        Instant occurredAt
) { }
