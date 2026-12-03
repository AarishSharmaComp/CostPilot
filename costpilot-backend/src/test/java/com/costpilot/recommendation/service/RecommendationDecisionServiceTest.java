package com.costpilot.recommendation.service;

import com.costpilot.aws.dto.MetricQualityResponse;
import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.service.MetricObservationQualityService;
import com.costpilot.recommendation.dto.RecommendationDecisionRequest;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.entity.RecommendationResizeAction;
import com.costpilot.recommendation.repository.RecommendationRepository;
import com.costpilot.recommendation.repository.RecommendationResizeActionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecommendationDecisionServiceTest {

    private static final UUID RECOMMENDATION_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final UUID RESOURCE_ID = UUID.randomUUID();

    private RecommendationRepository recommendationRepository;
    private RecommendationResizeActionRepository actionRepository;
    private MetricObservationQualityService metricQualityService;
    private AuditEventService auditEventService;
    private RecommendationDecisionService service;
    private Recommendation recommendation;

    @BeforeEach
    void setUp() {
        recommendationRepository = mock(RecommendationRepository.class);
        actionRepository = mock(RecommendationResizeActionRepository.class);
        metricQualityService = mock(MetricObservationQualityService.class);
        auditEventService = mock(AuditEventService.class);
        service = new RecommendationDecisionService(
                recommendationRepository,
                actionRepository,
                metricQualityService,
                new ObjectMapper(),
                auditEventService
        );
        recommendation = actionableRecommendation();
        when(recommendationRepository.findForDecision(RECOMMENDATION_ID))
                .thenReturn(Optional.of(recommendation));
        when(actionRepository.findByRecommendation_Id(RECOMMENDATION_ID))
                .thenReturn(Optional.empty());
        when(actionRepository.save(any(RecommendationResizeAction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(metricQualityService.getQuality(RESOURCE_ID)).thenReturn(freshLowUsageMetrics());
    }

    @Test
    void approvalRecordsDecisionAndQueuesResizeOnlyAfterExplicitImpactConfirmation() {
        var response = service.approve(
                RECOMMENDATION_ID,
                "admin@example.com",
                new RecommendationDecisionRequest(true, "Reviewed for the dev service.")
        );

        assertEquals("QUEUED", response.status());
        assertEquals("m5.large", response.currentInstanceType());
        assertEquals("m5.medium", response.targetInstanceType());
        assertEquals("admin@example.com", response.decidedBy());
        assertEquals("APPROVED", recommendation.getStatus());
        verify(actionRepository).save(any(RecommendationResizeAction.class));
        verify(recommendationRepository).save(recommendation);
        verify(auditEventService).record(
                "admin@example.com", "RECOMMENDATION_APPROVED", "SUCCESS",
                "Approved resize from m5.large to m5.medium; queued for preflight.",
                recommendation.getAwsAccount(), recommendation.getResource(), RECOMMENDATION_ID, null
        );
    }

    @Test
    void approvalWithoutExplicitImpactConfirmationIsRejectedBeforePersistence() {
        assertThrows(ResponseStatusException.class, () -> service.approve(
                RECOMMENDATION_ID,
                "admin@example.com",
                new RecommendationDecisionRequest(false, null)
        ));

        verify(actionRepository, never()).save(any(RecommendationResizeAction.class));
        verify(recommendationRepository, never()).save(any(Recommendation.class));
    }

    @Test
    void rejectPersistsActorAndNoteWithoutCreatingAnAwsResizeJob() {
        var response = service.reject(
                RECOMMENDATION_ID,
                "admin@example.com",
                new RecommendationDecisionRequest(null, "Workload owner declined.")
        );

        assertEquals("REJECTED", response.status());
        assertEquals("Workload owner declined.", response.decisionNote());
        assertEquals("REJECTED", recommendation.getStatus());
        verify(auditEventService).record(
                "admin@example.com", "RECOMMENDATION_REJECTED", "REJECTED",
                "Rejected the EC2 right-sizing recommendation. No AWS changes were made.",
                recommendation.getAwsAccount(), recommendation.getResource(), RECOMMENDATION_ID, null
        );
        verify(metricQualityService, never()).getQuality(any());
        verify(actionRepository).save(any(RecommendationResizeAction.class));
        verify(recommendationRepository).save(recommendation);
    }

    @Test
    void approvalStopsWhenLatestMetricEvidenceNoLongerSupportsDownsizing() {
        when(metricQualityService.getQuality(RESOURCE_ID)).thenReturn(List.of(
                metric("CPUUtilization", 52.0, 88.0),
                metric("mem_used_percent", 20.0, 60.0)
        ));

        assertThrows(ResponseStatusException.class, () -> service.approve(
                RECOMMENDATION_ID,
                "admin@example.com",
                new RecommendationDecisionRequest(true, null)
        ));

        verify(actionRepository, never()).save(any(RecommendationResizeAction.class));
        verify(recommendationRepository, never()).save(any(Recommendation.class));
    }

    private Recommendation actionableRecommendation() {
        AwsAccount account = new AwsAccount();
        account.setId(ACCOUNT_ID);
        account.setAccountId("123456789012");
        account.setRoleArn("arn:aws:iam::123456789012:role/CostPilotRole");

        AwsRegion region = new AwsRegion();
        region.setCode("ap-south-1");
        AwsResource resource = new AwsResource();
        resource.setId(RESOURCE_ID);
        resource.setAwsAccount(account);
        resource.setRegion(region);
        resource.setResourceId("i-0123456789abcdef0");
        resource.setServiceName("EC2");
        resource.setResourceType("INSTANCE");
        resource.setStatus("running");
        resource.setInstanceType("m5.large");
        resource.setTerraformManaged(false);

        Recommendation item = new Recommendation();
        ReflectionTestUtils.setField(item, "id", RECOMMENDATION_ID);
        item.setAwsAccount(account);
        item.setResource(resource);
        item.setRecommendationType("RIGHTSIZE_EC2");
        item.setStatus("PENDING");
        item.setEnvironment("development");
        item.setProductionDependency(false);
        item.setTerraformManaged(false);
        item.setCurrentConfiguration("{\"instanceType\":\"m5.large\"}");
        item.setRecommendedConfiguration("{\"instanceType\":\"m5.medium\","
                + "\"projectedCpuP95Percent\":30,\"projectedCpuP99Percent\":60,"
                + "\"projectedMemoryP95Percent\":30,\"projectedMemoryP99Percent\":60}");
        item.setEstimatedMonthlySavings(BigDecimal.valueOf(18));
        item.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return item;
    }

    private List<MetricQualityResponse> freshLowUsageMetrics() {
        return List.of(
                metric("CPUUtilization", 20.0, 50.0),
                metric("mem_used_percent", 30.0, 60.0)
        );
    }

    private MetricQualityResponse metric(String name, double p95, double p99) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return new MetricQualityResponse(
                name,
                "AWS/EC2",
                "AVAILABLE",
                "Percent",
                300,
                now.minusDays(14),
                now,
                4032,
                3900,
                96.7,
                now.minusMinutes(5),
                false,
                15.0,
                p95,
                p99,
                p99,
                null
        );
    }
}
