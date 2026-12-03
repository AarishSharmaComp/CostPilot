package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.entity.ResourceMetric;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.aws.repository.ResourceMetricRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataRequest;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataResponse;
import software.amazon.awssdk.services.cloudwatch.model.Dimension;
import software.amazon.awssdk.services.cloudwatch.model.ListMetricsRequest;
import software.amazon.awssdk.services.cloudwatch.model.ListMetricsResponse;
import software.amazon.awssdk.services.cloudwatch.model.Metric;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataResult;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CloudWatchMetricServiceTest {

    private AwsResourceRepository resourceRepository;
    private ResourceMetricRepository metricRepository;
    private AwsEc2ClientFactory clientFactory;
    private MetricCollectionProperties properties;
    private CloudWatchClient cloudWatchClient;
    private CloudWatchMetricService service;
    private AwsAccount account;
    private AwsResource resource;

    @BeforeEach
    void setUp() {
        resourceRepository = mock(AwsResourceRepository.class);
        metricRepository = mock(ResourceMetricRepository.class);
        clientFactory = mock(AwsEc2ClientFactory.class);
        properties = new MetricCollectionProperties();
        cloudWatchClient = mock(CloudWatchClient.class);
        service = new CloudWatchMetricService(
                resourceRepository,
                metricRepository,
                clientFactory,
                properties
        );

        account = new AwsAccount();
        account.setId(UUID.randomUUID());
        resource = new AwsResource();
        resource.setId(UUID.randomUUID());
        resource.setAwsAccount(account);
        resource.setResourceId("i-0123456789abcdef0");
        resource.setServiceName("EC2");
        AwsRegion region = new AwsRegion();
        region.setCode("us-west-2");
        resource.setRegion(region);
        when(resourceRepository.findById(resource.getId()))
                .thenReturn(Optional.of(resource));
        when(clientFactory.createCloudWatchClient(account, "us-west-2"))
                .thenReturn(cloudWatchClient);
    }

    @Test
    void collectsMetricResultsAcrossPagesAndKeepsMetricFamiliesDistinct() {
        Instant end = CloudWatchMetricService.currentWindow(
                Instant.now(), properties).end();
        Instant sampleTime = end.minusSeconds(properties.getPeriodSeconds());
        MetricDataResult networkIn = result("m1", sampleTime, 600.0);
        MetricDataResult ebsRead = result("m8", sampleTime, 1200.0);
        MetricDataResult memory = result("m11", sampleTime, 44.0);
        when(cloudWatchClient.listMetrics(any(ListMetricsRequest.class)))
                .thenReturn(ListMetricsResponse.builder()
                        .metrics(memoryMetric(
                                resource.getResourceId(), true))
                        .build());
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder()
                        .metricDataResults(networkIn)
                        .nextToken("page-2")
                        .build())
                .thenReturn(GetMetricDataResponse.builder()
                        .metricDataResults(ebsRead, memory)
                        .build());

        int saved = service.syncMetrics(resource.getId());

        assertEquals(3, saved);
        org.mockito.ArgumentCaptor<GetMetricDataRequest> pageCaptor =
                org.mockito.ArgumentCaptor.forClass(GetMetricDataRequest.class);
        verify(cloudWatchClient, times(2)).getMetricData(pageCaptor.capture());
        assertNull(pageCaptor.getAllValues().get(0).nextToken());
        assertEquals("page-2", pageCaptor.getAllValues().get(1).nextToken());
        verify(clientFactory).createCloudWatchClient(account, "us-west-2");
        verify(metricRepository).save(org.mockito.ArgumentMatchers.argThat(metric ->
                "NetworkIn".equals(metric.getMetricName())
                        && "AWS/EC2".equals(metric.getMetricNamespace())
                        && "Bytes".equals(metric.getUnit())
                        && "Sum".equals(metric.getStatistic())
                        && metric.getValue() == 600.0
        ));
        verify(metricRepository).save(org.mockito.ArgumentMatchers.argThat(metric ->
                "EBSReadBytes".equals(metric.getMetricName())
                        && "AWS/EC2".equals(metric.getMetricNamespace())
                        && "Bytes".equals(metric.getUnit())
        ));
        verify(metricRepository).save(org.mockito.ArgumentMatchers.argThat(metric ->
                "mem_used_percent".equals(metric.getMetricName())
                        && "CWAgent".equals(metric.getMetricNamespace())
                        && "Percent".equals(metric.getUnit())
        ));
    }

    @Test
    void queriesUseFiveMinuteSumsAndSeparateInstanceStoreFromEbsAndAgentMetrics() {
        when(cloudWatchClient.listMetrics(any(ListMetricsRequest.class)))
                .thenReturn(ListMetricsResponse.builder()
                        .metrics(memoryMetric(resource.getResourceId(), true))
                        .build());
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder().build());

        service.syncMetrics(resource.getId());

        org.mockito.ArgumentCaptor<GetMetricDataRequest> captor =
                org.mockito.ArgumentCaptor.forClass(GetMetricDataRequest.class);
        verify(cloudWatchClient).getMetricData(captor.capture());
        GetMetricDataRequest request = captor.getValue();
        assertEquals(properties.getObservationWindowDays() * 24L * 60 * 60,
                request.endTime().getEpochSecond() - request.startTime().getEpochSecond());
        assertEquals(12, request.metricDataQueries().size());
        var byName = request.metricDataQueries().stream()
                .collect(java.util.stream.Collectors.toMap(
                        query -> query.metricStat().metric().metricName(),
                        query -> query
                ));
        assertEquals(300, byName.get("NetworkIn").metricStat().period());
        assertEquals("Sum", byName.get("NetworkIn").metricStat().stat());
        assertEquals("Bytes", byName.get("NetworkIn").metricStat().unitAsString());
        assertEquals("Sum", byName.get("NetworkOut").metricStat().stat());
        assertEquals("Bytes", byName.get("NetworkOut").metricStat().unitAsString());
        assertEquals("Sum", byName.get("DiskReadBytes").metricStat().stat());
        assertEquals("Bytes", byName.get("DiskReadBytes").metricStat().unitAsString());
        assertEquals("Sum", byName.get("DiskWriteBytes").metricStat().stat());
        assertEquals("Bytes", byName.get("DiskWriteBytes").metricStat().unitAsString());
        assertEquals("Count", byName.get("DiskReadOps").metricStat().unitAsString());
        assertEquals("Count", byName.get("DiskWriteOps").metricStat().unitAsString());
        assertEquals("AWS/EC2", byName.get("DiskReadBytes").metricStat()
                .metric().namespace());
        assertEquals("AWS/EC2", byName.get("EBSReadBytes").metricStat()
                .metric().namespace());
        assertEquals("Bytes", byName.get("EBSReadBytes").metricStat().unitAsString());
        assertEquals("Bytes", byName.get("EBSWriteBytes").metricStat().unitAsString());
        assertEquals("Count", byName.get("EBSReadOps").metricStat().unitAsString());
        assertEquals("Count", byName.get("EBSWriteOps").metricStat().unitAsString());
        assertTrue(byName.containsKey("EBSReadBytes"));
        assertEquals("Average", byName.get("CPUUtilization").metricStat().stat());
        assertEquals("Percent", byName.get("CPUUtilization").metricStat().unitAsString());
        assertEquals("CWAgent", byName.get("mem_used_percent").metricStat()
                .metric().namespace());
        assertEquals(4, byName.get("mem_used_percent").metricStat()
                .metric().dimensions().size());
        var memoryDimensions = byName.get("mem_used_percent").metricStat()
                .metric().dimensions().stream()
                .collect(java.util.stream.Collectors.toMap(
                        Dimension::name, Dimension::value));
        assertEquals("ami-123", memoryDimensions.get("ImageId"));
        assertEquals(resource.getResourceId(), memoryDimensions.get("InstanceId"));
        assertEquals("m7i.large", memoryDimensions.get("InstanceType"));
        assertEquals("workers", memoryDimensions.get("AutoScalingGroupName"));
        assertEquals("Average", byName.get("mem_used_percent").metricStat().stat());
        assertEquals("Percent", byName.get("mem_used_percent").metricStat().unitAsString());
        assertEquals(0, Math.floorMod(request.startTime().getEpochSecond(), 300));
        assertEquals(0, Math.floorMod(request.endTime().getEpochSecond(), 300));
        assertEquals("i-0123456789abcdef0", byName.get("NetworkIn")
                .metricStat().metric().dimensions().get(0).value());
    }

    @Test
    void supportsTwoHourObservationWindowForResizeFlowTesting() {
        properties.setObservationWindowHours(2L);

        CloudWatchMetricService.Window window = CloudWatchMetricService.currentWindow(
                Instant.parse("2026-12-03T03:23:17Z"), properties);

        assertEquals(2 * 60 * 60,
                window.end().getEpochSecond() - window.start().getEpochSecond());
        assertEquals(24,
                (window.end().getEpochSecond() - window.start().getEpochSecond())
                        / properties.getPeriodSeconds());
        assertEquals(0, Math.floorMod(window.start().getEpochSecond(), 300));
        assertEquals(0, Math.floorMod(window.end().getEpochSecond(), 300));
    }

    @Test
    void discoversCloudWatchAgentDimensionsAcrossPages() {
        Instant end = CloudWatchMetricService.currentWindow(
                Instant.now(), properties).end();
        when(cloudWatchClient.listMetrics(any(ListMetricsRequest.class)))
                .thenReturn(ListMetricsResponse.builder()
                        .nextToken("next")
                        .build())
                .thenReturn(ListMetricsResponse.builder()
                        .metrics(memoryMetric(resource.getResourceId(), true))
                        .build());
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder()
                        .metricDataResults(result(
                                "m11", end.minusSeconds(300), 55.0))
                        .build());

        assertEquals(1, service.syncMetrics(resource.getId()));

        org.mockito.ArgumentCaptor<ListMetricsRequest> listCaptor =
                org.mockito.ArgumentCaptor.forClass(ListMetricsRequest.class);
        verify(cloudWatchClient, times(2)).listMetrics(listCaptor.capture());
        assertNull(listCaptor.getAllValues().get(0).nextToken());
        ListMetricsRequest secondPage = listCaptor.getAllValues().get(1);
        assertEquals("next", secondPage.nextToken());
        assertEquals("CWAgent", secondPage.namespace());
        assertEquals("mem_used_percent", secondPage.metricName());
        assertEquals("InstanceId", secondPage.dimensions().get(0).name());
        assertEquals(resource.getResourceId(), secondPage.dimensions().get(0).value());
        verify(metricRepository).save(org.mockito.ArgumentMatchers.argThat(metric ->
                "mem_used_percent".equals(metric.getMetricName())
                        && metric.getValue() == 55.0
        ));
    }

    @Test
    void missingCloudWatchAgentMetricDoesNotBlockNativeMetricQueries() {
        when(cloudWatchClient.listMetrics(any(ListMetricsRequest.class)))
                .thenReturn(ListMetricsResponse.builder().build());
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder().build());

        assertEquals(0, service.syncMetrics(resource.getId()));

        org.mockito.ArgumentCaptor<GetMetricDataRequest> captor =
                org.mockito.ArgumentCaptor.forClass(GetMetricDataRequest.class);
        verify(cloudWatchClient).getMetricData(captor.capture());
        List<String> queriedMetricNames = captor.getValue().metricDataQueries().stream()
                .map(query -> query.metricStat().metric().metricName())
                .toList();
        assertEquals(11, queriedMetricNames.size());
        assertFalse(queriedMetricNames.contains("mem_used_percent"));
    }

    @Test
    void ignoresSamplesWithMissingOrOutOfWindowTimestamps() {
        Instant end = CloudWatchMetricService.currentWindow(
                Instant.now(), properties).end();
        Instant valid = end.minusSeconds(properties.getPeriodSeconds());
        Instant future = end.plusSeconds(properties.getPeriodSeconds());
        MetricDataResult result = MetricDataResult.builder()
                .id("m1")
                .timestamps(valid, future)
                // The third value has no corresponding timestamp and is ignored.
                .values(600.0, 900.0, 1000.0)
                .build();
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder()
                        .metricDataResults(result)
                        .build());

        assertEquals(1, service.syncMetrics(resource.getId()));
        verify(metricRepository).save(org.mockito.ArgumentMatchers.argThat(metric ->
                "NetworkIn".equals(metric.getMetricName())
                        && LocalDateTime.ofInstant(valid, ZoneOffset.UTC)
                        .equals(metric.getTimestamp())
                        && metric.getValue() == 600.0
        ));
    }

    @Test
    void duplicateSamplesInACloudWatchResultArePersistedOnlyOnce() {
        Instant end = CloudWatchMetricService.currentWindow(
                Instant.now(), properties).end();
        Instant sampleTime = end.minusSeconds(properties.getPeriodSeconds());
        MetricDataResult duplicateNetworkSamples = MetricDataResult.builder()
                .id("m1")
                .timestamps(sampleTime, sampleTime)
                .values(600.0, 600.0)
                .build();
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder()
                        .metricDataResults(duplicateNetworkSamples)
                        .build());

        assertEquals(1, service.syncMetrics(resource.getId()));

        org.mockito.ArgumentCaptor<ResourceMetric> sampleCaptor =
                org.mockito.ArgumentCaptor.forClass(ResourceMetric.class);
        verify(metricRepository, times(1)).save(sampleCaptor.capture());
        assertEquals(600.0, sampleCaptor.getValue().getValue());
        assertEquals(LocalDateTime.ofInstant(sampleTime, ZoneOffset.UTC),
                sampleCaptor.getValue().getTimestamp());
    }

    @Test
    void existingSampleIsUpdatedWhenCloudWatchReturnsARevision() {
        Instant end = CloudWatchMetricService.currentWindow(
                Instant.now(), properties).end();
        Instant sampleTime = end.minusSeconds(properties.getPeriodSeconds());
        LocalDateTime storedTimestamp = LocalDateTime.ofInstant(sampleTime, ZoneOffset.UTC);
        when(cloudWatchClient.getMetricData(any(GetMetricDataRequest.class)))
                .thenReturn(GetMetricDataResponse.builder()
                        .metricDataResults(result("m1", sampleTime, 900.0))
                        .build());
        ResourceMetric existing = new ResourceMetric();
        existing.setResource(resource);
        existing.setMetricName("NetworkIn");
        existing.setMetricNamespace("AWS/EC2");
        existing.setTimestamp(storedTimestamp);
        existing.setValue(800.0);
        existing.setUnit("Bytes");
        existing.setStatistic("Sum");
        LocalDateTime originalCreatedAt = LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
        existing.setCreatedAt(originalCreatedAt);
        when(metricRepository
                .findFirstByResource_IdAndMetricNameAndTimestampAndStatisticOrderByIdAsc(
                        resource.getId(), "NetworkIn", storedTimestamp, "Sum"))
                .thenReturn(java.util.Optional.of(existing));

        assertEquals(1, service.syncMetrics(resource.getId()));
        verify(metricRepository).save(org.mockito.ArgumentMatchers.argThat(sample ->
                sample == existing && sample.getValue() == 900.0
                        && originalCreatedAt.equals(sample.getCreatedAt())
        ));
    }

    private static MetricDataResult result(String id, Instant timestamp, double value) {
        return MetricDataResult.builder()
                .id(id)
                .timestamps(timestamp)
                .values(value)
                .build();
    }

    private static Metric memoryMetric(String instanceId, boolean withDefaultDimensions) {
        Metric.Builder metric = Metric.builder()
                .namespace("CWAgent")
                .metricName("mem_used_percent")
                .dimensions(Dimension.builder()
                        .name("InstanceId")
                        .value(instanceId)
                        .build());
        if (withDefaultDimensions) {
            metric.dimensions(
                    Dimension.builder().name("ImageId").value("ami-123").build(),
                    Dimension.builder().name("InstanceId").value(instanceId).build(),
                    Dimension.builder().name("InstanceType").value("m7i.large").build(),
                    Dimension.builder().name("AutoScalingGroupName").value("workers").build()
            );
        }
        return metric.build();
    }
}
