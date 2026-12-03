package com.costpilot.aws.service;

import com.costpilot.aws.dto.MetricQualityResponse;
import com.costpilot.aws.entity.ResourceMetric;
import com.costpilot.aws.repository.ResourceMetricRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class MetricObservationQualityServiceTest {

    private MetricCollectionProperties properties;
    private MetricObservationQualityService service;
    private ResourceMetricRepository metricRepository;

    @BeforeEach
    void setUp() {
        properties = new MetricCollectionProperties();
        properties.setObservationWindowDays(1);
        metricRepository = mock(ResourceMetricRepository.class);
        service = new MetricObservationQualityService(
                metricRepository, properties);
    }

    @Test
    void convertsPeriodSumsToRatesAndCalculatesNearestRankPercentiles() {
        Instant now = Instant.parse("2026-10-10T12:00:00Z");
        Instant end = alignedEnd(now);
        List<ResourceMetric> samples = List.of(
                metric("NetworkIn", "AWS/EC2", "Bytes", "Sum", 300.0,
                        end.minusSeconds(20 * 60)),
                metric("NetworkIn", "AWS/EC2", "Bytes", "Sum", 600.0,
                        end.minusSeconds(15 * 60)),
                metric("NetworkIn", "AWS/EC2", "Bytes", "Sum", 900.0,
                        end.minusSeconds(10 * 60)),
                metric("NetworkIn", "AWS/EC2", "Bytes", "Sum", 1200.0,
                        end.minusSeconds(5 * 60))
        );

        MetricQualityResponse quality = find(
                service.summarizeSamples(samples, now), "NetworkIn");

        assertEquals("Bytes/Second", quality.unit());
        assertEquals(4, quality.actualSampleCount());
        assertEquals(4.0 / 288.0 * 100.0, quality.coveragePercent(), 0.0001);
        assertEquals(2.5, quality.average(), 0.0001);
        assertEquals(4.0, quality.p95(), 0.0001);
        assertEquals(4.0, quality.p99(), 0.0001);
        assertEquals(4.0, quality.peak(), 0.0001);
        assertEquals("INSUFFICIENT_COVERAGE", quality.availability());
    }

    @Test
    void sparseObservationsAreIncompleteAndOldLatestSampleIsStale() {
        Instant now = Instant.parse("2026-10-10T12:00:00Z");
        Instant end = alignedEnd(now);
        List<ResourceMetric> samples = List.of(metric(
                "CPUUtilization", "AWS/EC2", "Percent", "Average", 12.5,
                end.minusSeconds(60 * 60)));

        MetricQualityResponse quality = find(
                service.summarizeSamples(samples, now), "CPUUtilization");

        assertEquals(288, quality.expectedSampleCount());
        assertEquals(1, quality.actualSampleCount());
        assertEquals(1.0 / 288 * 100.0, quality.coveragePercent(), 0.0001);
        assertEquals(LocalDateTime.ofInstant(
                end.minusSeconds(60 * 60), ZoneOffset.UTC),
                quality.latestSampleTimestamp());
        assertEquals("INSUFFICIENT_COVERAGE", quality.availability());
        assertTrue(quality.stale());
        assertEquals(12.5, quality.average(), 0.0001);
    }

    @Test
    void missingMemoryAndInvalidOrMisattributedTimestampsStayUnavailable() {
        Instant now = Instant.parse("2026-10-10T12:00:00Z");
        Instant end = alignedEnd(now);
        Instant start = end.minusSeconds(24 * 60 * 60);
        List<ResourceMetric> samples = List.of(
                metric("NetworkOut", "AWS/EC2", "Bytes", "Sum", 100.0,
                        start.minusSeconds(300)),
                metric("NetworkOut", "AWS/EC2", "Bytes", "Sum", 100.0, end),
                metric("NetworkOut", "CWAgent", "Bytes", "Sum", 100.0,
                        end.minusSeconds(300)),
                metric("DiskReadOps", "AWS/EC2", "Count", "Sum", 0.0,
                        end.minusSeconds(300)),
                metricWithNullTimestamp("NetworkOut", "AWS/EC2", "Bytes", "Sum", 100.0)
        );

        List<MetricQualityResponse> quality = service.summarizeSamples(samples, now);

        MetricQualityResponse memory = find(quality, "mem_used_percent");
        assertEquals("MISSING", memory.availability());
        assertNull(memory.average());
        assertNull(memory.p95());
        assertNull(memory.p99());
        assertNull(memory.peak());
        assertFalse(memory.stale());
        assertTrue(memory.missingReason().contains("CWAgent"));

        MetricQualityResponse networkOut = find(quality, "NetworkOut");
        assertEquals("MISSING", networkOut.availability());
        assertEquals(0, networkOut.actualSampleCount());
        assertNull(networkOut.average());

        MetricQualityResponse diskOps = find(quality, "DiskReadOps");
        assertEquals(0.0, diskOps.average());
        assertEquals("Operations/Second", diskOps.unit());
    }

    @Test
    void fullExpectedCoveragePassesTheConfiguredThreshold() {
        Instant now = Instant.parse("2026-10-10T12:00:00Z");
        Instant end = alignedEnd(now);
        Instant start = end.minusSeconds(24 * 60 * 60);
        List<ResourceMetric> samples = new ArrayList<>();
        for (int index = 0; index < 288; index++) {
            samples.add(metric(
                    "NetworkOut", "AWS/EC2", "Bytes", "Sum", 300.0,
                    start.plusSeconds(index * 300L)
            ));
        }

        MetricQualityResponse quality = find(
                service.summarizeSamples(samples, now), "NetworkOut");

        assertEquals("AVAILABLE", quality.availability());
        assertEquals(100.0, quality.coveragePercent(), 0.0001);
        assertEquals(288, quality.actualSampleCount());
    }

    @Test
    void observationWindowAlignsBothBoundariesToTheConfiguredPeriod() {
        properties.setObservationWindowDays(14);
        Instant now = Instant.parse("2026-10-10T12:03:47Z");

        CloudWatchMetricService.Window window =
                CloudWatchMetricService.currentWindow(now, properties);

        assertEquals(0, Math.floorMod(window.start().getEpochSecond(), 300));
        assertEquals(0, Math.floorMod(window.end().getEpochSecond(), 300));
        assertEquals(14L * 24 * 60 * 60,
                window.end().getEpochSecond() - window.start().getEpochSecond());
        assertEquals(14L * 24 * 12,
                (window.end().getEpochSecond() - window.start().getEpochSecond()) / 300);
    }

    @Test
    void qualityCountsStartBoundaryButExcludesEndBoundary() {
        Instant now = Instant.parse("2026-10-10T12:00:00Z");
        Instant end = alignedEnd(now);
        Instant start = end.minusSeconds(24 * 60 * 60);
        List<ResourceMetric> samples = List.of(
                metric("CPUUtilization", "AWS/EC2", "Percent", "Average", 10.0, start),
                metric("CPUUtilization", "AWS/EC2", "Percent", "Average", 20.0,
                        end.minusSeconds(300)),
                metric("CPUUtilization", "AWS/EC2", "Percent", "Average", 90.0, end),
                metric("CPUUtilization", "AWS/EC2", "Percent", "Average", 99.0,
                        start.minusSeconds(300))
        );

        MetricQualityResponse quality = find(
                service.summarizeSamples(samples, now), "CPUUtilization");

        assertEquals(288, quality.expectedSampleCount());
        assertEquals(2, quality.actualSampleCount());
        assertEquals(15.0, quality.average(), 0.0001);
        assertEquals(20.0, quality.peak(), 0.0001);
    }

    @Test
    void qualityLookupIsScopedToTheRequestedResource() {
        UUID resourceId = UUID.randomUUID();

        service.getQuality(resourceId);

        verify(metricRepository).findByResource_IdAndTimestampBetween(
                eq(resourceId), any(LocalDateTime.class), any(LocalDateTime.class));
    }

    private static Instant alignedEnd(Instant instant) {
        long seconds = instant.getEpochSecond();
        return Instant.ofEpochSecond(seconds - Math.floorMod(seconds, 300));
    }

    private static MetricQualityResponse find(
            List<MetricQualityResponse> quality,
            String metricName
    ) {
        return quality.stream()
                .filter(item -> metricName.equals(item.metricName()))
                .findFirst()
                .orElseThrow();
    }

    private static ResourceMetric metric(
            String name,
            String namespace,
            String unit,
            String statistic,
            Double value,
            Instant timestamp
    ) {
        ResourceMetric sample = new ResourceMetric();
        sample.setMetricName(name);
        sample.setMetricNamespace(namespace);
        sample.setUnit(unit);
        sample.setStatistic(statistic);
        sample.setValue(value);
        sample.setTimestamp(LocalDateTime.ofInstant(timestamp, ZoneOffset.UTC));
        return sample;
    }

    private static ResourceMetric metricWithNullTimestamp(
            String name,
            String namespace,
            String unit,
            String statistic,
            Double value
    ) {
        ResourceMetric sample = new ResourceMetric();
        sample.setMetricName(name);
        sample.setMetricNamespace(namespace);
        sample.setUnit(unit);
        sample.setStatistic(statistic);
        sample.setValue(value);
        sample.setTimestamp(null);
        return sample;
    }
}
