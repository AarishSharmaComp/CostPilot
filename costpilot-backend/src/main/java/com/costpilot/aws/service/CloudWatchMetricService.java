package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.entity.ResourceMetric;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.aws.repository.ResourceMetricRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.Dimension;
import software.amazon.awssdk.services.cloudwatch.model.DimensionFilter;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataRequest;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataResponse;
import software.amazon.awssdk.services.cloudwatch.model.ListMetricsRequest;
import software.amazon.awssdk.services.cloudwatch.model.ListMetricsResponse;
import software.amazon.awssdk.services.cloudwatch.model.Metric;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataQuery;
import software.amazon.awssdk.services.cloudwatch.model.MetricStat;
import software.amazon.awssdk.services.cloudwatch.model.StandardUnit;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CloudWatchMetricService {

    private final AwsEc2ClientFactory awsEc2ClientFactory;
    private final AwsResourceRepository awsResourceRepository;
    private final ResourceMetricRepository resourceMetricRepository;
    private final MetricCollectionProperties properties;

    public CloudWatchMetricService(
            AwsResourceRepository awsResourceRepository,
            ResourceMetricRepository resourceMetricRepository,
            AwsEc2ClientFactory awsEc2ClientFactory,
            MetricCollectionProperties properties
    ) {
        this.awsResourceRepository = awsResourceRepository;
        this.resourceMetricRepository = resourceMetricRepository;
        this.awsEc2ClientFactory = awsEc2ClientFactory;
        this.properties = properties;
    }

    /** Kept for the existing CPU-only synchronization route. */
    @Transactional
    public int syncCpuMetrics(UUID resourceId) {
        return sync(resourceId, List.of(MetricDefinition.CPU));
    }

    /** Collects all supported EC2 metrics using the resource's account and region. */
    @Transactional
    public int syncMetrics(UUID resourceId) {
        return sync(resourceId, MetricDefinition.ALL);
    }

    private int sync(UUID resourceId, List<MetricDefinition> definitions) {
        AwsResource resource = awsResourceRepository.findById(resourceId)
                .orElseThrow(() -> new IllegalArgumentException("AWS resource not found"));

        if (!"EC2".equalsIgnoreCase(resource.getServiceName())) {
            throw new IllegalArgumentException("Resource is not an EC2 resource");
        }
        if (resource.getAwsAccount() == null || resource.getRegion() == null
                || resource.getRegion().getCode() == null
                || resource.getResourceId() == null) {
            throw new IllegalStateException(
                    "EC2 resource is missing its account, region, or AWS instance ID"
            );
        }

        Window window = currentWindow(Instant.now(), properties);
        List<MetricDataQuery> queries = new ArrayList<>(definitions.size());
        Map<String, MetricDefinition> definitionsByQueryId = new HashMap<>();
        int queryIndex = 0;
        for (MetricDefinition definition : definitions) {
            if (definition == MetricDefinition.MEMORY_USED_PERCENT) {
                continue;
            }
            String queryId = "m" + queryIndex++;
            definitionsByQueryId.put(queryId, definition);
            queries.add(buildQuery(queryId, definition, resource, properties));
        }

        int savedCount = 0;
        Set<SampleKey> savedInThisSync = new HashSet<>();
        try (CloudWatchClient client = awsEc2ClientFactory.createCloudWatchClient(
                resource.getAwsAccount(), resource.getRegion().getCode())) {
            if (definitions.contains(MetricDefinition.MEMORY_USED_PERCENT)) {
                Metric memoryMetric = discoverMemoryMetric(client, resource);
                if (memoryMetric != null) {
                    String queryId = "m" + queryIndex;
                    definitionsByQueryId.put(
                            queryId, MetricDefinition.MEMORY_USED_PERCENT);
                    queries.add(buildQuery(
                            queryId,
                            MetricDefinition.MEMORY_USED_PERCENT,
                            memoryMetric.dimensions(),
                            properties
                    ));
                }
            }

            String nextToken = null;
            Set<String> seenTokens = new HashSet<>();
            do {
                GetMetricDataRequest.Builder request = GetMetricDataRequest.builder()
                        .startTime(window.start())
                        .endTime(window.end())
                        .metricDataQueries(queries)
                        .scanBy("TimestampAscending");
                if (nextToken != null) {
                    request.nextToken(nextToken);
                }

                GetMetricDataResponse response = client.getMetricData(request.build());
                if (response.metricDataResults() != null) {
                    for (var result : response.metricDataResults()) {
                        MetricDefinition definition = definitionsByQueryId.get(result.id());
                        if (definition == null || result.timestamps() == null
                                || result.values() == null) {
                            continue;
                        }

                        int count = Math.min(result.timestamps().size(), result.values().size());
                        for (int index = 0; index < count; index++) {
                            Instant timestamp = result.timestamps().get(index);
                            Double value = result.values().get(index);
                            if (!isValidSample(timestamp, value, window)) {
                                continue;
                            }

                            LocalDateTime utcTimestamp = LocalDateTime.ofInstant(
                                    timestamp, ZoneOffset.UTC);
                            SampleKey key = new SampleKey(
                                    definition.storedName(),
                                    utcTimestamp,
                                    definition.statistic()
                            );
                            if (!savedInThisSync.add(key)) {
                                continue;
                            }

                            var existingSample = resourceMetricRepository
                                    .findFirstByResource_IdAndMetricNameAndTimestampAndStatisticOrderByIdAsc(
                                            resource.getId(),
                                            definition.storedName(),
                                            utcTimestamp,
                                            definition.statistic());
                            boolean newSample = existingSample.isEmpty();
                            ResourceMetric sample = existingSample.orElseGet(ResourceMetric::new);
                            sample.setResource(resource);
                            sample.setMetricName(definition.storedName());
                            sample.setMetricNamespace(definition.namespace());
                            sample.setTimestamp(utcTimestamp);
                            sample.setValue(value);
                            sample.setUnit(definition.storedUnit());
                            sample.setStatistic(definition.statistic());
                            if (newSample) {
                                sample.setCreatedAt(LocalDateTime.ofInstant(
                                        Instant.now(), ZoneOffset.UTC));
                            }
                            resourceMetricRepository.save(sample);
                            savedCount++;
                        }
                    }
                }

                nextToken = response.nextToken();
            } while (nextToken != null && seenTokens.add(nextToken));
        }
        return savedCount;
    }

    /**
     * CloudWatch Agent metrics can include additional dimensions such as
     * ImageId, InstanceType, and AutoScalingGroupName. Discover the emitted
     * dimension set before querying so the exact existing metric is requested.
     */
    private static Metric discoverMemoryMetric(
            CloudWatchClient client,
            AwsResource resource
    ) {
        List<Metric> candidates = new ArrayList<>();
        String nextToken = null;
        Set<String> seenTokens = new HashSet<>();
        do {
            ListMetricsRequest.Builder request = ListMetricsRequest.builder()
                    .namespace(MetricDefinition.MEMORY_USED_PERCENT.namespace())
                    .metricName(MetricDefinition.MEMORY_USED_PERCENT.cloudWatchName())
                    .dimensions(DimensionFilter.builder()
                            .name("InstanceId")
                            .value(resource.getResourceId())
                            .build());
            if (nextToken != null) {
                request.nextToken(nextToken);
            }

            ListMetricsResponse response = client.listMetrics(request.build());
            if (response != null && response.metrics() != null) {
                for (Metric metric : response.metrics()) {
                    if (hasInstanceDimension(metric, resource.getResourceId())) {
                        candidates.add(metric);
                    }
                }
            }
            nextToken = response == null ? null : response.nextToken();
        } while (nextToken != null && seenTokens.add(nextToken));

        return candidates.stream()
                .min(Comparator
                        .comparingInt((Metric metric) -> metric.dimensions().size())
                        .thenComparing(CloudWatchMetricService::dimensionKey))
                .orElse(null);
    }

    private static boolean hasInstanceDimension(Metric metric, String instanceId) {
        return metric != null
                && MetricDefinition.MEMORY_USED_PERCENT.namespace()
                .equals(metric.namespace())
                && MetricDefinition.MEMORY_USED_PERCENT.cloudWatchName()
                .equals(metric.metricName())
                && metric.dimensions() != null
                && metric.dimensions().stream().anyMatch(dimension ->
                        "InstanceId".equals(dimension.name())
                                && instanceId.equals(dimension.value()));
    }

    private static String dimensionKey(Metric metric) {
        if (metric.dimensions() == null) {
            return "";
        }
        return metric.dimensions().stream()
                .map(dimension -> dimension.name() + "=" + dimension.value())
                .sorted()
                .collect(Collectors.joining("|"));
    }

    static MetricDataQuery buildQuery(
            String queryId,
            MetricDefinition definition,
            AwsResource resource,
            MetricCollectionProperties properties
    ) {
        Dimension instanceDimension = Dimension.builder()
                .name("InstanceId")
                .value(resource.getResourceId())
                .build();
        return buildQuery(queryId, definition, List.of(instanceDimension), properties);
    }

    private static MetricDataQuery buildQuery(
            String queryId,
            MetricDefinition definition,
            List<Dimension> dimensions,
            MetricCollectionProperties properties
    ) {
        Metric metric = Metric.builder()
                .namespace(definition.namespace())
                .metricName(definition.cloudWatchName())
                .dimensions(dimensions)
                .build();
        MetricStat metricStat = MetricStat.builder()
                .metric(metric)
                .period(validatedPeriod(properties))
                .stat(definition.statistic())
                .unit(StandardUnit.fromValue(definition.cloudWatchUnit()))
                .build();
        return MetricDataQuery.builder()
                .id(queryId)
                .metricStat(metricStat)
                .returnData(true)
                .build();
    }

    static Window currentWindow(Instant now, MetricCollectionProperties properties) {
        int period = validatedPeriod(properties);
        long windowSeconds = properties.getObservationWindowSeconds();
        if (windowSeconds <= 0 || windowSeconds % period != 0) {
            throw new IllegalStateException(
                    "Metric observation window must be a positive multiple of the configured period"
            );
        }
        long alignedEndEpochSecond = now.getEpochSecond()
                - Math.floorMod(now.getEpochSecond(), period);
        Instant end = Instant.ofEpochSecond(alignedEndEpochSecond);
        return new Window(end.minusSeconds(windowSeconds), end);
    }

    static int validatedPeriod(MetricCollectionProperties properties) {
        int period = properties.getPeriodSeconds();
        if (period <= 0) {
            throw new IllegalStateException("Metric period must be positive");
        }
        return period;
    }

    private static boolean isValidSample(Instant timestamp, Double value, Window window) {
        return timestamp != null
                && value != null
                && Double.isFinite(value)
                && !timestamp.isBefore(window.start())
                && timestamp.isBefore(window.end());
    }

    record Window(Instant start, Instant end) {
    }

    private record SampleKey(
            String metricName,
            LocalDateTime timestamp,
            String statistic
    ) {
    }
}
