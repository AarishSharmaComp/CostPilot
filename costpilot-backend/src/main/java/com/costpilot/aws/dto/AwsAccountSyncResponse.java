package com.costpilot.aws.dto;

public record AwsAccountSyncResponse(
        int regionsDiscovered,
        boolean regionSyncSucceeded,
        int resourcesDiscovered,
        boolean resourceSyncSucceeded,
        int costRecordsSaved,
        boolean costSyncSucceeded,
        int metricSamplesSaved,
        int metricSyncFailures,
        boolean metricSyncSucceeded,
        int recommendationsGenerated,
        boolean recommendationGenerationSucceeded
) {
}
