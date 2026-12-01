package com.costpilot.agent.dto;

import java.util.List;

public record AgentRecommendationReviewResponse(
        String validationStatus,
        boolean technicallyValid,
        double confidenceAdjustment,
        String reasoning,
        List<String> missingEvidence,
        String suggestedAction,
        List<String> safetyConcerns
) {
}
