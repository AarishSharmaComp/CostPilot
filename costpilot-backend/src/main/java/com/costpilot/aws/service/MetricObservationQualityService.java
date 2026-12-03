package com.costpilot.aws.service;

import com.costpilot.aws.dto.MetricQualityResponse;
import com.costpilot.aws.entity.ResourceMetric;
import com.costpilot.aws.repository.ResourceMetricRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class MetricObservationQualityService {

    private final ResourceMetricRepository resourceMetricRepository;
    private final MetricCollectionProperties properties;

    public MetricObservationQualityService(
            ResourceMetricRepository resourceMetricRepository,
            MetricCollectionProperties properties
    ) {
        this.resourceMetricRepository = resourceMetricRepository;
        this.properties = properties;
    }

    public List<MetricQualityResponse> getQuality(UUID resourceId) {
        Instant now = Instant.now();
        CloudWatchMetricService.Window window =
                CloudWatchMetricService.currentWindow(now, properties);
        List<ResourceMetric> samples = resourceMetricRepository
                .findByResource_IdAndTimestampBetween(
                        resourceId,
                        LocalDateTime.ofInstant(window.start(), ZoneOffset.UTC),
                        LocalDateTime.ofInstant(window.end(), ZoneOffset.UTC)
                );
        return summarizeSamples(samples, now);
    }

    List<MetricQualityResponse> summarizeSamples(
            List<ResourceMetric> samples,
            Instant now
    ) {
        CloudWatchMetricService.Window window =
                CloudWatchMetricService.currentWindow(now, properties);
        long windowSeconds = window.end().getEpochSecond() - window.start().getEpochSecond();
        int periodSeconds = CloudWatchMetricService.validatedPeriod(properties);
        long expectedSampleCount = windowSeconds / periodSeconds;
        double minimumCoverageRatio = properties.getMinimumCoverageRatio();
        if (!Double.isFinite(minimumCoverageRatio)
                || minimumCoverageRatio < 0 || minimumCoverageRatio > 1) {
            throw new IllegalStateException(
                    "Metric minimum coverage ratio must be between 0 and 1"
            );
        }

        List<MetricQualityResponse> responses = new ArrayList<>(MetricDefinition.ALL.size());
        for (MetricDefinition definition : MetricDefinition.ALL) {
            responses.add(summarize(
                    definition,
                    samples,
                    window.start(),
                    window.end(),
                    expectedSampleCount,
                    periodSeconds,
                    minimumCoverageRatio,
                    properties.getStaleAfterMinutes()
            ));
        }
        return responses;
    }

    private MetricQualityResponse summarize(
            MetricDefinition definition,
            List<ResourceMetric> samples,
            Instant windowStart,
            Instant windowEnd,
            long expectedSampleCount,
            int periodSeconds,
            double minimumCoverageRatio,
            long staleAfterMinutes
    ) {
        Map<Instant, Double> valuesByTimestamp = new LinkedHashMap<>();
        for (ResourceMetric sample : samples) {
            if (sample == null || sample.getTimestamp() == null
                    || sample.getValue() == null
                    || !Double.isFinite(sample.getValue())
                    || !definition.storedName().equals(sample.getMetricName())
                    || !definition.namespace().equals(sample.getMetricNamespace())
                    || !definition.statistic().equals(sample.getStatistic())) {
                continue;
            }
            Instant timestamp = sample.getTimestamp().toInstant(ZoneOffset.UTC);
            if (timestamp.isBefore(windowStart) || !timestamp.isBefore(windowEnd)) {
                continue;
            }
            valuesByTimestamp.putIfAbsent(timestamp, sample.getValue());
        }

        List<Double> convertedValues = valuesByTimestamp.values().stream()
                .map(value -> definition.normalizeByPeriod()
                        ? value / periodSeconds
                        : value)
                .sorted(Comparator.naturalOrder())
                .toList();
        long actualCount = valuesByTimestamp.size();
        double coverageRatio = expectedSampleCount == 0
                ? 0
                : Math.min(1.0, (double) actualCount / expectedSampleCount);
        String availability;
        String missingReason = null;
        if (actualCount == 0) {
            availability = "MISSING";
            missingReason = definition.missingReason();
        } else if (coverageRatio < minimumCoverageRatio) {
            availability = "INSUFFICIENT_COVERAGE";
            missingReason = "Only " + actualCount + " of " + expectedSampleCount
                    + " expected samples are available in the observation window.";
        } else {
            availability = "AVAILABLE";
        }

        Instant latestTimestamp = valuesByTimestamp.keySet().stream()
                .max(Comparator.naturalOrder())
                .orElse(null);
        boolean stale = latestTimestamp != null
                && latestTimestamp.isBefore(windowEnd.minusSeconds(
                        Math.max(0, staleAfterMinutes) * 60));

        return new MetricQualityResponse(
                definition.storedName(),
                definition.namespace(),
                availability,
                definition.summaryUnit(),
                periodSeconds,
                LocalDateTime.ofInstant(windowStart, ZoneOffset.UTC),
                LocalDateTime.ofInstant(windowEnd, ZoneOffset.UTC),
                expectedSampleCount,
                actualCount,
                coverageRatio * 100.0,
                latestTimestamp == null
                        ? null
                        : LocalDateTime.ofInstant(latestTimestamp, ZoneOffset.UTC),
                stale,
                average(convertedValues),
                percentile(convertedValues, 0.95),
                percentile(convertedValues, 0.99),
                convertedValues.isEmpty()
                        ? null
                        : convertedValues.get(convertedValues.size() - 1),
                missingReason
        );
    }

    private static Double average(List<Double> sortedValues) {
        if (sortedValues.isEmpty()) {
            return null;
        }
        double sum = 0;
        for (Double value : sortedValues) {
            sum += value;
        }
        return sum / sortedValues.size();
    }

    /** Nearest-rank percentile, with ranks numbered from one. */
    private static Double percentile(List<Double> sortedValues, double percentile) {
        if (sortedValues.isEmpty()) {
            return null;
        }
        int rank = (int) Math.ceil(percentile * sortedValues.size());
        return sortedValues.get(Math.max(0, rank - 1));
    }
}
