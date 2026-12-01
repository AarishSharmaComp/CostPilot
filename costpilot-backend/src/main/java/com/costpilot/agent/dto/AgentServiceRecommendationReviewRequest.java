package com.costpilot.agent.dto;

import java.util.Map;

public record AgentServiceRecommendationReviewRequest(
        Map<String, Object> recommendation
) {
}
