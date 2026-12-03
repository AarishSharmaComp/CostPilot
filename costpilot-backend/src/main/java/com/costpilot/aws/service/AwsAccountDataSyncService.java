package com.costpilot.aws.service;

import com.costpilot.aws.dto.AwsAccountSyncResponse;
import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.service.CostRecordService;
import com.costpilot.recommendation.service.RecommendationGenerationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Runs the user-triggered AWS ingestion path in dependency order. */
@Service
public class AwsAccountDataSyncService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwsAccountDataSyncService.class);

    private final AwsAccountRepository accountRepository;
    private final AwsRegionService regionService;
    private final AwsResourceSyncService resourceSyncService;
    private final CostRecordService costRecordService;
    private final AwsResourceRepository resourceRepository;
    private final CloudWatchMetricService metricService;
    private final RecommendationGenerationService recommendationGenerationService;
    private final AuditEventService auditEventService;

    public AwsAccountDataSyncService(
            AwsAccountRepository accountRepository,
            AwsRegionService regionService,
            AwsResourceSyncService resourceSyncService,
            CostRecordService costRecordService,
            AwsResourceRepository resourceRepository,
            CloudWatchMetricService metricService,
            RecommendationGenerationService recommendationGenerationService,
            AuditEventService auditEventService
    ) {
        this.accountRepository = accountRepository;
        this.regionService = regionService;
        this.resourceSyncService = resourceSyncService;
        this.costRecordService = costRecordService;
        this.resourceRepository = resourceRepository;
        this.metricService = metricService;
        this.recommendationGenerationService = recommendationGenerationService;
        this.auditEventService = auditEventService;
    }

    public AwsAccountSyncResponse sync(UUID accountId) {
        return sync(accountId, "CostPilot system");
    }

    public AwsAccountSyncResponse sync(UUID accountId, String actor) {
        if (accountId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }
        AwsAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "AWS account not found"));

        int regionsDiscovered = 0;
        boolean regionSyncSucceeded = false;
        try {
            regionsDiscovered = regionService.syncRegions(accountId);
            regionSyncSucceeded = true;
        } catch (RuntimeException exception) {
            LOGGER.warn("AWS region discovery failed for CostPilot account {}", accountId);
        }

        int resourcesDiscovered = 0;
        boolean resourceSyncSucceeded = false;
        try {
            resourcesDiscovered = resourceSyncService.syncEc2Resources(accountId);
            resourceSyncSucceeded = true;
        } catch (RuntimeException exception) {
            LOGGER.warn("EC2 inventory sync failed for CostPilot account {}", accountId);
        }

        int costRecordsSaved = 0;
        boolean costSyncSucceeded = true;
        try {
            costRecordsSaved = costRecordService.syncCosts(accountId);
        } catch (RuntimeException exception) {
            costSyncSucceeded = false;
            LOGGER.warn("Cost Explorer sync failed for CostPilot account {}", accountId);
        }

        int metricSamplesSaved = 0;
        int metricSyncFailures = 0;
        boolean metricSyncSucceeded = true;
        List<AwsResource> resources = List.of();
        try {
            resources = resourceRepository.findByAwsAccount_Id(accountId);
        } catch (RuntimeException exception) {
            metricSyncSucceeded = false;
            metricSyncFailures++;
            LOGGER.warn("Could not load EC2 resources for metric sync in CostPilot account {}", accountId);
        }
        for (AwsResource resource : resources) {
            if (!"EC2".equalsIgnoreCase(resource.getServiceName())
                    || !"INSTANCE".equalsIgnoreCase(resource.getResourceType())
                    || !"running".equalsIgnoreCase(resource.getStatus())) {
                continue;
            }
            try {
                metricSamplesSaved += metricService.syncMetrics(resource.getId());
            } catch (RuntimeException exception) {
                metricSyncSucceeded = false;
                metricSyncFailures++;
                LOGGER.warn("CloudWatch metric sync failed for resource {}", resource.getId());
            }
        }

        int recommendationsGenerated = 0;
        boolean recommendationGenerationSucceeded = false;
        try {
            recommendationsGenerated = recommendationGenerationService
                    .generateEc2Recommendations(accountId);
            recommendationGenerationSucceeded = true;
        } catch (RuntimeException exception) {
            LOGGER.warn("Recommendation generation failed for CostPilot account {}", accountId);
        }
        AwsAccountSyncResponse result = new AwsAccountSyncResponse(
                regionsDiscovered,
                regionSyncSucceeded,
                resourcesDiscovered,
                resourceSyncSucceeded,
                costRecordsSaved,
                costSyncSucceeded,
                metricSamplesSaved,
                metricSyncFailures,
                metricSyncSucceeded,
                recommendationsGenerated,
                recommendationGenerationSucceeded
        );
        boolean complete = result.regionSyncSucceeded()
                && result.resourceSyncSucceeded()
                && result.costSyncSucceeded()
                && result.metricSyncSucceeded()
                && result.recommendationGenerationSucceeded();
        List<String> incompleteStages = new ArrayList<>();
        if (!result.regionSyncSucceeded()) incompleteStages.add("region discovery");
        if (!result.resourceSyncSucceeded()) incompleteStages.add("EC2 inventory");
        if (!result.costSyncSucceeded()) incompleteStages.add("Cost Explorer");
        if (!result.metricSyncSucceeded()) incompleteStages.add("CloudWatch metrics");
        if (!result.recommendationGenerationSucceeded()) incompleteStages.add("recommendation generation");
        String summary = "AWS sync finished: " + regionsDiscovered + " regions, "
                + resourcesDiscovered + " resources, " + costRecordsSaved + " cost rows, "
                + metricSamplesSaved + " metric samples (" + metricSyncFailures + " failures), "
                + recommendationsGenerated + " recommendations generated.";
        if (!incompleteStages.isEmpty()) {
            summary += " Incomplete stages: " + String.join(", ", incompleteStages) + ".";
        }
        auditEventService.record(
                actor,
                "AWS_SYNC_COMPLETED",
                complete ? "SUCCESS" : "PARTIAL",
                summary,
                account,
                null,
                null,
                null
        );
        return result;
    }
}
