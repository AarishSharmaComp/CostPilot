package com.costpilot.recommendation.dto;

public record ManualResizeRequest(
        String targetInstanceType,
        Boolean confirmImpact,
        String note
) {
}
