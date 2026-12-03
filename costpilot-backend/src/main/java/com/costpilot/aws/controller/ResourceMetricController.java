package com.costpilot.aws.controller;

import com.costpilot.aws.dto.ResourceMetricResponse;
import com.costpilot.aws.service.ResourceMetricQueryService;
import com.costpilot.aws.service.MetricObservationQualityService;
import com.costpilot.aws.dto.MetricQualityResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/aws/resources")
public class ResourceMetricController {

    private final ResourceMetricQueryService resourceMetricQueryService;
    private final MetricObservationQualityService metricObservationQualityService;

    public ResourceMetricController(
            ResourceMetricQueryService resourceMetricQueryService,
            MetricObservationQualityService metricObservationQualityService
    ) {
        this.resourceMetricQueryService = resourceMetricQueryService;
        this.metricObservationQualityService = metricObservationQualityService;
    }

    @GetMapping("/{resourceId}/metrics")
    public List<ResourceMetricResponse> getMetrics(
            @PathVariable UUID resourceId
    ) {
        return resourceMetricQueryService.getMetrics(resourceId);
    }

    @GetMapping("/{resourceId}/metrics/{metricName}")
    public List<ResourceMetricResponse> getMetricsByName(
            @PathVariable UUID resourceId,
            @PathVariable String metricName
    ) {
        return resourceMetricQueryService.getMetricsByName(
                resourceId,
                metricName
        );
    }

    @GetMapping("/{resourceId}/metrics/quality")
    public List<MetricQualityResponse> getMetricQuality(
            @PathVariable UUID resourceId
    ) {
        return metricObservationQualityService.getQuality(resourceId);
    }
}
