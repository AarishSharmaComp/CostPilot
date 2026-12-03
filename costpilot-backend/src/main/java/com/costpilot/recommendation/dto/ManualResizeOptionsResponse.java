package com.costpilot.recommendation.dto;

import java.util.List;

public record ManualResizeOptionsResponse(
        String currentInstanceType,
        int currentVcpus,
        double currentMemoryGiB,
        String regionCode,
        List<ManualResizeOptionResponse> options
) {
}
