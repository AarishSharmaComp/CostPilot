package com.costpilot.agent.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record AgentRecommendationReviewRequest(
        @NotNull UUID recommendationId,
        @NotNull UUID accountId
) {
}
