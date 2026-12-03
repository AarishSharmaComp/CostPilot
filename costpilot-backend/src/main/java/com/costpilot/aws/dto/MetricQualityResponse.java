package com.costpilot.aws.dto;

import java.time.LocalDateTime;

public record MetricQualityResponse(
        String metricName,
        String namespace,
        String availability,
        String unit,
        int periodSeconds,
        LocalDateTime observationWindowStart,
        LocalDateTime observationWindowEnd,
        long expectedSampleCount,
        long actualSampleCount,
        double coveragePercent,
        LocalDateTime latestSampleTimestamp,
        boolean stale,
        Double average,
        Double p95,
        Double p99,
        Double peak,
        String missingReason
) {
}
