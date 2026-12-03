package com.costpilot.recommendation.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record RecommendationResizeActionResponse(
        UUID id,
        UUID recommendationId,
        String actionType,
        String instanceId,
        String regionCode,
        String currentInstanceType,
        String targetInstanceType,
        String status,
        String message,
        String decidedBy,
        String decisionNote,
        LocalDateTime decisionAt,
        LocalDateTime startedAt,
        LocalDateTime finishedAt,
        LocalDateTime updatedAt
) {
}
