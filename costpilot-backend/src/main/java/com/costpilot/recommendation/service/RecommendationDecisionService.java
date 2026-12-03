package com.costpilot.recommendation.service;

import com.costpilot.aws.dto.MetricQualityResponse;
import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.service.MetricObservationQualityService;
import com.costpilot.recommendation.dto.RecommendationDecisionRequest;
import com.costpilot.recommendation.dto.RecommendationResizeActionResponse;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.entity.RecommendationResizeAction;
import com.costpilot.recommendation.repository.RecommendationRepository;
import com.costpilot.recommendation.repository.RecommendationResizeActionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RecommendationDecisionService {

    private final RecommendationRepository recommendationRepository;
    private final RecommendationResizeActionRepository actionRepository;
    private final MetricObservationQualityService metricQualityService;
    private final ObjectMapper objectMapper;
    private final AuditEventService auditEventService;

    public RecommendationDecisionService(
            RecommendationRepository recommendationRepository,
            RecommendationResizeActionRepository actionRepository,
            MetricObservationQualityService metricQualityService,
            ObjectMapper objectMapper,
            AuditEventService auditEventService
    ) {
        this.recommendationRepository = recommendationRepository;
        this.actionRepository = actionRepository;
        this.metricQualityService = metricQualityService;
        this.objectMapper = objectMapper;
        this.auditEventService = auditEventService;
    }

    @Transactional
    public RecommendationResizeActionResponse approve(
            UUID recommendationId,
            String actor,
            RecommendationDecisionRequest request
    ) {
        if (request == null || !Boolean.TRUE.equals(request.confirmImpact())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Confirm the non-production resource and expected downtime before approving."
            );
        }

        Recommendation recommendation = loadForDecision(recommendationId);
        requirePending(recommendation);
        if (actionRepository.findByRecommendation_Id(recommendationId).isPresent()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A decision has already been recorded for this recommendation."
            );
        }

        AwsResource resource = requireResizeResource(recommendation);
        InstanceTypes types = readInstanceTypes(recommendation);
        if (!types.current().equalsIgnoreCase(nullToEmpty(resource.getInstanceType()))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The instance type changed since this recommendation was generated. Sync AWS and regenerate it."
            );
        }
        requireSafeRecommendation(recommendation, resource, types);
        requireFreshEvidence(resource.getId());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        RecommendationResizeAction action = new RecommendationResizeAction();
        action.setActionType("RECOMMENDATION");
        action.setRecommendation(recommendation);
        action.setAwsAccount(recommendation.getAwsAccount());
        action.setResource(resource);
        action.setInstanceId(resource.getResourceId());
        action.setRegionCode(resource.getRegion().getCode());
        action.setCurrentInstanceType(types.current());
        action.setTargetInstanceType(types.target());
        action.setStatus("QUEUED");
        action.setMessage("Approved. CostPilot is waiting to verify the instance before resizing.");
        action.setDecidedBy(safeActor(actor));
        action.setDecisionNote(limitNote(request.note()));
        action.setImpactConfirmed(true);
        action.setDecisionAt(now);
        action.setCreatedAt(now);
        action.setUpdatedAt(now);
        RecommendationResizeAction savedAction = actionRepository.save(action);

        recommendation.setStatus("APPROVED");
        recommendation.setUpdatedAt(now);
        recommendationRepository.save(recommendation);
        auditEventService.record(
                actor,
                "RECOMMENDATION_APPROVED",
                "SUCCESS",
                "Approved resize from " + types.current() + " to " + types.target()
                        + "; queued for preflight.",
                recommendation.getAwsAccount(),
                resource,
                recommendation.getId(),
                savedAction.getId()
        );
        return toResponse(savedAction);
    }

    @Transactional
    public RecommendationResizeActionResponse reject(
            UUID recommendationId,
            String actor,
            RecommendationDecisionRequest request
    ) {
        Recommendation recommendation = loadForDecision(recommendationId);
        requirePending(recommendation);
        if (actionRepository.findByRecommendation_Id(recommendationId).isPresent()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A decision has already been recorded for this recommendation."
            );
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        RecommendationResizeAction action = new RecommendationResizeAction();
        action.setActionType("RECOMMENDATION");
        action.setRecommendation(recommendation);
        action.setAwsAccount(recommendation.getAwsAccount());
        action.setStatus("REJECTED");
        action.setMessage("Recommendation rejected. No AWS changes were made.");
        action.setDecidedBy(safeActor(actor));
        action.setDecisionNote(limitNote(request == null ? null : request.note()));
        action.setImpactConfirmed(false);
        action.setDecisionAt(now);
        action.setFinishedAt(now);
        action.setCreatedAt(now);
        action.setUpdatedAt(now);
        RecommendationResizeAction savedAction = actionRepository.save(action);

        recommendation.setStatus("REJECTED");
        recommendation.setUpdatedAt(now);
        recommendationRepository.save(recommendation);
        auditEventService.record(
                actor,
                "RECOMMENDATION_REJECTED",
                "REJECTED",
                "Rejected the EC2 right-sizing recommendation. No AWS changes were made.",
                recommendation.getAwsAccount(),
                recommendation.getResource(),
                recommendation.getId(),
                savedAction.getId()
        );
        return toResponse(savedAction);
    }

    @Transactional(readOnly = true)
    public RecommendationResizeActionResponse getAction(UUID recommendationId) {
        RecommendationResizeAction action = actionRepository
                .findByRecommendation_Id(recommendationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "No approval or resize action exists for this recommendation."
                ));
        return toResponse(action);
    }

    public void requireFreshEvidence(UUID resourceId) {
        Map<String, MetricQualityResponse> byName = new HashMap<>();
        metricQualityService.getQuality(resourceId)
                .forEach(metric -> byName.put(metric.metricName(), metric));
        MetricQualityResponse cpu = byName.get("CPUUtilization");
        MetricQualityResponse memory = byName.get("mem_used_percent");
        if (!isReliable(cpu) || !isReliable(memory)
                || cpu.p95() > 40.0 || cpu.p99() > 80.0
                || memory.p95() > 55.0 || memory.p99() > 85.0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Current CPU or memory evidence is missing, stale, incomplete, or no longer supports this resize. Sync metrics and regenerate the recommendation."
            );
        }
    }

    private Recommendation loadForDecision(UUID recommendationId) {
        return recommendationRepository.findForDecision(recommendationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Recommendation not found."
                ));
    }

    private void requirePending(Recommendation recommendation) {
        if (!"PENDING".equalsIgnoreCase(recommendation.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only a pending recommendation can be approved or rejected."
            );
        }
    }

    private AwsResource requireResizeResource(Recommendation recommendation) {
        AwsResource resource = recommendation.getResource();
        if (resource == null
                || !"EC2".equalsIgnoreCase(resource.getServiceName())
                || !"INSTANCE".equalsIgnoreCase(resource.getResourceType())
                || resource.getRegion() == null
                || resource.getRegion().getCode() == null
                || resource.getAwsAccount() == null
                || recommendation.getAwsAccount() == null
                || !resource.getAwsAccount().getId().equals(recommendation.getAwsAccount().getId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This recommendation is not linked to a valid EC2 resource in its AWS account."
            );
        }
        if (!"running".equalsIgnoreCase(resource.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The EC2 instance must be running before this recommendation can be approved."
            );
        }
        if (Boolean.TRUE.equals(resource.getTerraformManaged())
                || Boolean.TRUE.equals(recommendation.getTerraformManaged())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Terraform-managed instances must be changed through a reviewed Terraform plan."
            );
        }
        if (Boolean.TRUE.equals(recommendation.getProductionDependency())
                || isProduction(recommendation.getEnvironment())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Production resources are not eligible for automatic resizing in this MVP."
            );
        }
        return resource;
    }

    private void requireSafeRecommendation(
            Recommendation recommendation,
            AwsResource resource,
            InstanceTypes types
    ) {
        if (!"RIGHTSIZE_EC2".equalsIgnoreCase(recommendation.getRecommendationType())
                || !types.current().equalsIgnoreCase(nullToEmpty(resource.getInstanceType()))
                || recommendation.getEstimatedMonthlySavings() == null
                || recommendation.getEstimatedMonthlySavings().signum() <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This item is not a valid EC2 right-sizing recommendation."
            );
        }
    }

    private InstanceTypes readInstanceTypes(Recommendation recommendation) {
        try {
            JsonNode current = objectMapper.readTree(recommendation.getCurrentConfiguration());
            JsonNode target = objectMapper.readTree(recommendation.getRecommendedConfiguration());
            String currentType = current.path("instanceType").asText("").trim();
            String targetType = target.path("instanceType").asText("").trim();
            if (currentType.isBlank() || targetType.isBlank()
                    || currentType.equalsIgnoreCase(targetType)
                    || recommendation.getEstimatedMonthlySavings() == null
                    || recommendation.getEstimatedMonthlySavings().signum() <= 0
                    || !withinProjectedSafetyLimits(target)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This recommendation has no valid lower-cost target or safe projected capacity evidence."
                );
            }
            return new InstanceTypes(currentType, targetType);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The saved recommendation configuration cannot be used for execution."
            );
        }
    }

    private boolean withinProjectedSafetyLimits(JsonNode target) {
        return numberAtMost(target, "projectedCpuP95Percent", 60.0)
                && numberAtMost(target, "projectedCpuP99Percent", 85.0)
                && numberAtMost(target, "projectedMemoryP95Percent", 70.0)
                && numberAtMost(target, "projectedMemoryP99Percent", 90.0);
    }

    private boolean numberAtMost(JsonNode node, String field, double maximum) {
        return node.path(field).isNumber() && node.path(field).asDouble() <= maximum;
    }

    private boolean isReliable(MetricQualityResponse metric) {
        return metric != null
                && "AVAILABLE".equals(metric.availability())
                && !metric.stale()
                && metric.p95() != null
                && metric.p99() != null
                && metric.coveragePercent() >= 90.0
                && metric.observationWindowStart() != null
                && metric.observationWindowEnd() != null
                && metric.actualSampleCount() > 0
                && metric.expectedSampleCount() > 0;
    }

    private boolean isProduction(String environment) {
        return environment != null
                && ("prod".equalsIgnoreCase(environment.trim())
                || "production".equalsIgnoreCase(environment.trim()));
    }

    private String safeActor(String actor) {
        if (actor == null || actor.isBlank()) {
            return "ADMIN";
        }
        return actor.length() <= 255 ? actor : actor.substring(0, 255);
    }

    private String limitNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String trimmed = note.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private RecommendationResizeActionResponse toResponse(RecommendationResizeAction action) {
        return new RecommendationResizeActionResponse(
                action.getId(),
                action.getRecommendation().getId(),
                action.getActionType(),
                action.getInstanceId(),
                action.getRegionCode(),
                action.getCurrentInstanceType(),
                action.getTargetInstanceType(),
                action.getStatus(),
                action.getMessage(),
                action.getDecidedBy(),
                action.getDecisionNote(),
                action.getDecisionAt(),
                action.getStartedAt(),
                action.getFinishedAt(),
                action.getUpdatedAt()
        );
    }

    private record InstanceTypes(String current, String target) { }
}
