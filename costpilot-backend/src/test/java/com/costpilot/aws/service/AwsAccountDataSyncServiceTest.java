package com.costpilot.aws.service;

import com.costpilot.aws.dto.AwsAccountSyncResponse;
import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.cost.service.CostRecordService;
import com.costpilot.recommendation.service.RecommendationGenerationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AwsAccountDataSyncServiceTest {

    private final UUID accountId = UUID.randomUUID();
    private AwsAccountRepository accountRepository;
    private AwsRegionService regionService;
    private AwsResourceSyncService resourceSyncService;
    private CostRecordService costRecordService;
    private AwsResourceRepository resourceRepository;
    private CloudWatchMetricService metricService;
    private RecommendationGenerationService recommendationService;
    private AuditEventService auditEventService;
    private AwsAccountDataSyncService service;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AwsAccountRepository.class);
        regionService = mock(AwsRegionService.class);
        resourceSyncService = mock(AwsResourceSyncService.class);
        costRecordService = mock(CostRecordService.class);
        resourceRepository = mock(AwsResourceRepository.class);
        metricService = mock(CloudWatchMetricService.class);
        recommendationService = mock(RecommendationGenerationService.class);
        auditEventService = mock(AuditEventService.class);
        AwsAccount account = new AwsAccount();
        account.setId(accountId);
        account.setName("test-account");
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account));
        service = new AwsAccountDataSyncService(
                accountRepository,
                regionService,
                resourceSyncService,
                costRecordService,
                resourceRepository,
                metricService,
                recommendationService,
                auditEventService
        );
        when(accountRepository.existsById(accountId)).thenReturn(true);
    }

    @Test
    void syncsAllStagesInOrderAndCollectsMetricsForRunningEc2Only() {
        AwsResource running = resource("EC2", "INSTANCE", "running");
        AwsResource stopped = resource("EC2", "INSTANCE", "stopped");
        AwsResource lambda = resource("LAMBDA", "FUNCTION", "running");
        when(regionService.syncRegions(accountId)).thenReturn(4);
        when(resourceSyncService.syncEc2Resources(accountId)).thenReturn(5);
        when(costRecordService.syncCosts(accountId)).thenReturn(3);
        when(resourceRepository.findByAwsAccount_Id(accountId)).thenReturn(List.of(running, stopped, lambda));
        when(metricService.syncMetrics(running.getId())).thenReturn(7);
        when(recommendationService.generateEc2Recommendations(accountId)).thenReturn(2);

        AwsAccountSyncResponse result = service.sync(accountId);

        assertEquals(4, result.regionsDiscovered());
        assertTrue(result.regionSyncSucceeded());
        assertEquals(5, result.resourcesDiscovered());
        assertTrue(result.resourceSyncSucceeded());
        assertEquals(3, result.costRecordsSaved());
        assertTrue(result.costSyncSucceeded());
        assertEquals(7, result.metricSamplesSaved());
        assertEquals(0, result.metricSyncFailures());
        assertTrue(result.metricSyncSucceeded());
        assertEquals(2, result.recommendationsGenerated());
        assertTrue(result.recommendationGenerationSucceeded());

        var order = inOrder(regionService, resourceSyncService, costRecordService,
                resourceRepository, metricService, recommendationService);
        order.verify(regionService).syncRegions(accountId);
        order.verify(resourceSyncService).syncEc2Resources(accountId);
        order.verify(costRecordService).syncCosts(accountId);
        order.verify(resourceRepository).findByAwsAccount_Id(accountId);
        order.verify(metricService).syncMetrics(running.getId());
        order.verify(recommendationService).generateEc2Recommendations(accountId);
        verify(metricService, never()).syncMetrics(stopped.getId());
        verify(metricService, never()).syncMetrics(lambda.getId());
        verify(auditEventService).record(
                "CostPilot system", "AWS_SYNC_COMPLETED", "SUCCESS",
                "AWS sync finished: 4 regions, 5 resources, 3 cost rows, 7 metric samples (0 failures), 2 recommendations generated.",
                accountRepository.findById(accountId).orElseThrow(), null, null, null
        );
    }

    @Test
    void partialFailuresAreReportedAndDoNotStopLaterStages() {
        AwsResource first = resource("EC2", "INSTANCE", "running");
        AwsResource second = resource("EC2", "INSTANCE", "running");
        when(regionService.syncRegions(accountId)).thenThrow(new RuntimeException("region failure"));
        when(resourceSyncService.syncEc2Resources(accountId)).thenThrow(new RuntimeException("inventory failure"));
        when(costRecordService.syncCosts(accountId)).thenThrow(new RuntimeException("cost failure"));
        when(resourceRepository.findByAwsAccount_Id(accountId)).thenReturn(List.of(first, second));
        when(metricService.syncMetrics(first.getId())).thenThrow(new RuntimeException("metric failure"));
        when(metricService.syncMetrics(second.getId())).thenReturn(6);
        when(recommendationService.generateEc2Recommendations(accountId))
                .thenThrow(new RuntimeException("recommendation failure"));

        AwsAccountSyncResponse result = service.sync(accountId);

        assertFalse(result.regionSyncSucceeded());
        assertFalse(result.resourceSyncSucceeded());
        assertFalse(result.costSyncSucceeded());
        assertEquals(6, result.metricSamplesSaved());
        assertEquals(1, result.metricSyncFailures());
        assertFalse(result.metricSyncSucceeded());
        assertFalse(result.recommendationGenerationSucceeded());
        verify(recommendationService).generateEc2Recommendations(accountId);
        verify(metricService).syncMetrics(second.getId());
    }

    @Test
    void missingAccountReturnsNotFoundBeforeStartingAwsWork() {
        when(accountRepository.findById(accountId)).thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.sync(accountId)
        );

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        verify(regionService, never()).syncRegions(accountId);
        verify(resourceSyncService, never()).syncEc2Resources(accountId);
    }

    private AwsResource resource(String serviceName, String type, String status) {
        AwsResource resource = new AwsResource();
        resource.setId(UUID.randomUUID());
        resource.setServiceName(serviceName);
        resource.setResourceType(type);
        resource.setStatus(status);
        return resource;
    }
}
