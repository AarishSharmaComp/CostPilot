package com.costpilot.agent.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record AgentServiceRecommendationReviewResponse(
        @JsonProperty("validation_status") String validationStatus,
        @JsonProperty("technically_valid") Boolean technicallyValid,
        @JsonProperty("confidence_adjustment") Double confidenceAdjustment,
        String reasoning,
        @JsonProperty("missing_evidence") List<String> missingEvidence,
        @JsonProperty("suggested_action") String suggestedAction,
        @JsonProperty("safety_concerns") List<String> safetyConcerns
) {
}
