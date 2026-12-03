package com.costpilot.recommendation.dto;

public record ManualResizeOptionResponse(
        String instanceType,
        int vcpus,
        double memoryGiB
) {
}
