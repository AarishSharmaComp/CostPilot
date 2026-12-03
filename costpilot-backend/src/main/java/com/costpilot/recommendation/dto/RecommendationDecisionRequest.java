package com.costpilot.recommendation.dto;

public record RecommendationDecisionRequest(
        Boolean confirmImpact,
        String note
) {
}
