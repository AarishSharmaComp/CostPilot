package com.costpilot.recommendation.service;

import com.costpilot.aws.dto.MetricQualityResponse;
import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.service.AwsEc2ClientFactory;
import com.costpilot.aws.service.MetricObservationQualityService;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.entity.RecommendationResizeAction;
import com.costpilot.recommendation.repository.RecommendationRepository;
import com.costpilot.recommendation.repository.RecommendationResizeActionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.AttributeValue;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesRequest;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceType;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;
import software.amazon.awssdk.services.ec2.model.DeviceType;
import software.amazon.awssdk.services.ec2.model.StopInstancesRequest;
import software.amazon.awssdk.services.ec2.model.ModifyInstanceAttributeRequest;
import software.amazon.awssdk.services.ec2.model.StartInstancesRequest;
import software.amazon.awssdk.services.ec2.waiters.Ec2Waiter;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "costpilot.resize", name = "enabled", havingValue = "true", matchIfMissing = true)
public class Ec2ResizeJobWorker {

    private static final Logger logger = LoggerFactory.getLogger(Ec2ResizeJobWorker.class);
    private static final String QUEUED = "QUEUED";

    private final RecommendationResizeActionRepository actionRepository;
    private final RecommendationRepository recommendationRepository;
    private final AwsResourceRepository resourceRepository;
    private final AwsEc2ClientFactory clientFactory;
    private final MetricObservationQualityService metricQualityService;
    private final AuditEventService auditEventService;

    public Ec2ResizeJobWorker(
            RecommendationResizeActionRepository actionRepository,
            RecommendationRepository recommendationRepository,
            AwsResourceRepository resourceRepository,
            AwsEc2ClientFactory clientFactory,
            MetricObservationQualityService metricQualityService,
            AuditEventService auditEventService
    ) {
        this.actionRepository = actionRepository;
        this.recommendationRepository = recommendationRepository;
        this.resourceRepository = resourceRepository;
        this.clientFactory = clientFactory;
        this.metricQualityService = metricQualityService;
        this.auditEventService = auditEventService;
    }

    @Scheduled(fixedDelayString = "${costpilot.resize.poll-delay-ms:5000}")
    public void processNextQueuedResize() {
        actionRepository.findFirstByStatusOrderByCreatedAtAsc(QUEUED)
                .ifPresent(candidate -> {
                    LocalDateTime now = utcNow();
                    if (actionRepository.claim(candidate.getId(), QUEUED, "PREFLIGHT", now) == 1) {
                        execute(candidate.getId());
                    }
                });
    }

    private void execute(UUID actionId) {
        RecommendationResizeAction action = actionRepository.findWithAccountById(actionId)
                .orElse(null);
        if (action == null) {
            return;
        }
        boolean manual = "MANUAL".equalsIgnoreCase(action.getActionType());

        updateAction(actionId, "PREFLIGHT",
                manual
                        ? "Checking the manually selected instance size, opt-in tag, and AWS compatibility."
                        : "Checking the approved instance, opt-in tag, and current metrics.",
                false);
        String phase = "PREFLIGHT";
        boolean stoppedAndSafeToRestart = false;
        Ec2Client ec2 = null;
        Recommendation recommendation = null;
        AwsResource resource = null;
        try {
            recommendation = manual ? null : recommendationRepository
                    .findById(action.getRecommendation().getId())
                    .orElseThrow(() -> new IllegalStateException("Recommendation no longer exists."));
            resource = resourceRepository.findWithAccountAndRegionById(action.getResource().getId())
                    .orElseThrow(() -> new IllegalStateException("EC2 resource no longer exists."));
            requireActionResourceIdentity(action, resource);

            if (manual) {
                requireCurrentManualState(action, resource);
            } else {
                requireCurrentDatabaseState(action, recommendation, resource);
                requireFreshEvidence(resource.getId());
            }

            ec2 = clientFactory.createClient(action.getAwsAccount(), action.getRegionCode());
            Instance instance = describeInstance(ec2, action.getInstanceId());
            requireSafeAwsInstance(action, recommendation, resource, instance);
            requireCompatibleTargetType(
                    ec2,
                    action.getCurrentInstanceType(),
                    action.getTargetInstanceType(),
                    instance.architectureAsString(),
                    instance.virtualizationTypeAsString(),
                    manual
            );

            Ec2Waiter waiter = Ec2Waiter.builder().client(ec2).build();
            phase = "STOPPING";
            updateAction(actionId, phase,
                    manual ? "Stopping the EC2 instance for the requested size change."
                            : "Stopping the approved EC2 instance.", false);
            ec2.stopInstances(StopInstancesRequest.builder()
                    .instanceIds(action.getInstanceId())
                    .build());
            stoppedAndSafeToRestart = true;
            waiter.waitUntilInstanceStopped(DescribeInstancesRequest.builder()
                    .instanceIds(action.getInstanceId())
                    .build());

            phase = "MODIFYING";
            updateAction(actionId, phase,
                    "Instance stopped. Applying the " + (manual ? "requested" : "approved")
                            + " instance type.",
                    false);
            ec2.modifyInstanceAttribute(ModifyInstanceAttributeRequest.builder()
                    .instanceId(action.getInstanceId())
                    .instanceType(AttributeValue.builder()
                            .value(action.getTargetInstanceType())
                            .build())
                    .build());

            phase = "STARTING";
            updateAction(actionId, phase, "Instance type updated. Starting the instance.", false);
            ec2.startInstances(StartInstancesRequest.builder()
                    .instanceIds(action.getInstanceId())
                    .build());
            waiter.waitUntilInstanceRunning(DescribeInstancesRequest.builder()
                    .instanceIds(action.getInstanceId())
                    .build());
            stoppedAndSafeToRestart = false;

            resource.setInstanceType(action.getTargetInstanceType());
            resource.setStatus("running");
            resource.setUpdatedAt(utcNow());
            resourceRepository.save(resource);

            if (recommendation != null) {
                recommendation.setStatus("APPLIED");
                recommendation.setUpdatedAt(utcNow());
                recommendationRepository.save(recommendation);
            }
            updateAction(actionId, "SUCCEEDED",
                    (manual ? "Manual resize completed. The instance is running as "
                            : "Resize completed. The instance is running as ")
                            + action.getTargetInstanceType() + ".",
                    true);
        } catch (Exception exception) {
            logger.error("EC2 resize action {} failed during {}", actionId, phase, exception);
            boolean restarted = false;
            if (ec2 != null && stoppedAndSafeToRestart) {
                try {
                    Instance recoveryInstance = describeInstance(ec2, action.getInstanceId());
                    String recoveryState = recoveryInstance.state() == null
                            ? "" : recoveryInstance.state().nameAsString();
                    if ("stopping".equalsIgnoreCase(recoveryState)) {
                        Ec2Waiter.builder().client(ec2).build()
                                .waitUntilInstanceStopped(DescribeInstancesRequest.builder()
                                        .instanceIds(action.getInstanceId())
                                        .build());
                        recoveryState = "stopped";
                    }
                    if ("stopped".equalsIgnoreCase(recoveryState)) {
                        ec2.startInstances(StartInstancesRequest.builder()
                                .instanceIds(action.getInstanceId())
                                .build());
                    } else if (!"pending".equalsIgnoreCase(recoveryState)
                            && !"running".equalsIgnoreCase(recoveryState)) {
                        throw new IllegalStateException(
                                "The EC2 instance entered an unexpected state during resize recovery.");
                    }
                    if (!"running".equalsIgnoreCase(recoveryState)) {
                        Ec2Waiter.builder().client(ec2).build()
                                .waitUntilInstanceRunning(DescribeInstancesRequest.builder()
                                        .instanceIds(action.getInstanceId())
                                        .build());
                    }
                    recoveryInstance = describeInstance(ec2, action.getInstanceId());
                    if (!"running".equalsIgnoreCase(recoveryInstance.state().nameAsString())) {
                        throw new IllegalStateException("The EC2 instance did not return to running state.");
                    }
                    restarted = true;
                    if (resource == null && action.getResource() != null) {
                        resource = resourceRepository.findWithAccountAndRegionById(action.getResource().getId())
                                .orElse(null);
                    }
                    if (resource != null) {
                        resource.setInstanceType(recoveryInstance.instanceTypeAsString());
                        resource.setStatus("running");
                        resource.setUpdatedAt(utcNow());
                        resourceRepository.save(resource);
                    }
                } catch (Exception recoveryException) {
                    logger.error("Unable to restart EC2 instance {} after resize failure",
                            action.getInstanceId(), recoveryException);
                }
            }

            String message = "Resize failed during " + phase + ". ";
            if (restarted) {
                message += "CostPilot started the instance again; verify its type and application health.";
            } else if (stoppedAndSafeToRestart) {
                message += "The instance may still be stopped; check its state in AWS before taking action.";
            } else {
                message += "Check the instance state in AWS before retrying.";
            }
            if (action.getRecommendation() != null) {
                recommendationRepository.findById(action.getRecommendation().getId()).ifPresent(current -> {
                    current.setStatus("FAILED");
                    current.setUpdatedAt(utcNow());
                    recommendationRepository.save(current);
                });
            }
            updateAction(actionId, "FAILED", message, true);
        } finally {
            if (ec2 != null) {
                ec2.close();
            }
        }
    }

    private void requireCurrentDatabaseState(
            RecommendationResizeAction action,
            Recommendation recommendation,
            AwsResource resource
    ) {
        if (!"APPROVED".equalsIgnoreCase(recommendation.getStatus())
                || !"running".equalsIgnoreCase(resource.getStatus())
                || !action.getCurrentInstanceType().equalsIgnoreCase(resource.getInstanceType())
                || Boolean.TRUE.equals(resource.getTerraformManaged())
                || Boolean.TRUE.equals(recommendation.getTerraformManaged())
                || Boolean.TRUE.equals(recommendation.getProductionDependency())
                || isProduction(recommendation.getEnvironment())) {
            throw new IllegalStateException("The recommendation or resource changed after approval.");
        }
        if (!action.isImpactConfirmed()) {
            throw new IllegalStateException("The resize impact was not explicitly confirmed.");
        }
    }

    private void requireActionResourceIdentity(
            RecommendationResizeAction action,
            AwsResource resource
    ) {
        if (action.getAwsAccount() == null || resource.getAwsAccount() == null
                || resource.getRegion() == null
                || !action.getAwsAccount().getId().equals(resource.getAwsAccount().getId())
                || !equalsIgnoreCase(action.getRegionCode(), resource.getRegion().getCode())
                || !equalsIgnoreCase(action.getInstanceId(), resource.getResourceId())) {
            throw new IllegalStateException("The resize action no longer matches the selected AWS resource.");
        }
    }

    private void requireCurrentManualState(
            RecommendationResizeAction action,
            AwsResource resource
    ) {
        if (resource == null
                || !"running".equalsIgnoreCase(resource.getStatus())
                || !equalsIgnoreCase(action.getCurrentInstanceType(), resource.getInstanceType())
                || Boolean.TRUE.equals(resource.getTerraformManaged())
                || isProduction(resource.getEnvironment())
                || !action.isImpactConfirmed()) {
            throw new IllegalStateException("The instance changed or is no longer eligible for the manual resize.");
        }
    }

    private void requireFreshEvidence(UUID resourceId) {
        Map<String, MetricQualityResponse> byName = new HashMap<>();
        metricQualityService.getQuality(resourceId)
                .forEach(metric -> byName.put(metric.metricName(), metric));
        MetricQualityResponse cpu = byName.get("CPUUtilization");
        MetricQualityResponse memory = byName.get("mem_used_percent");
        if (!isReliable(cpu) || !isReliable(memory)
                || cpu.p95() > 40.0 || cpu.p99() > 80.0
                || memory.p95() > 55.0 || memory.p99() > 85.0) {
            throw new IllegalStateException(
                    "Current metrics are stale, incomplete, or no longer support this resize."
            );
        }
    }

    private Instance describeInstance(Ec2Client ec2, String instanceId) {
        var response = ec2.describeInstances(request -> request.instanceIds(instanceId));
        return response.reservations().stream()
                .flatMap(reservation -> reservation.instances().stream())
                .filter(instance -> instanceId.equals(instance.instanceId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("AWS no longer returns this EC2 instance."));
    }

    private void requireSafeAwsInstance(
            RecommendationResizeAction action,
            Recommendation recommendation,
            AwsResource resource,
            Instance instance
    ) {
        if (!"running".equalsIgnoreCase(instance.state().nameAsString())) {
            throw new IllegalStateException("AWS reports the instance is not running.");
        }
        if (!action.getCurrentInstanceType().equalsIgnoreCase(instance.instanceTypeAsString())) {
            throw new IllegalStateException("AWS reports a different instance type than the approved source type.");
        }
        if (instance.rootDeviceType() != DeviceType.EBS) {
            throw new IllegalStateException("Only EBS-backed instances can be resized by this workflow.");
        }
        if (instance.instanceLifecycleAsString() != null
                && !instance.instanceLifecycleAsString().isBlank()) {
            throw new IllegalStateException("Spot and other non-standard EC2 lifecycles are not supported.");
        }
        boolean resizeTagPresent = instance.tags().stream()
                .anyMatch(tag -> "CostPilotResize".equals(tag.key())
                        && "true".equalsIgnoreCase(tag.value()));
        if (!resizeTagPresent) {
            throw new IllegalStateException("The instance must have the CostPilotResize=true tag.");
        }
        boolean autoScalingManaged = instance.tags().stream()
                .anyMatch(tag -> "aws:autoscaling:groupname".equalsIgnoreCase(tag.key()));
        boolean terraformManaged = Boolean.TRUE.equals(resource.getTerraformManaged())
                || (recommendation != null && Boolean.TRUE.equals(recommendation.getTerraformManaged()))
                || instance.tags().stream().anyMatch(tag -> {
                    String key = tag.key() == null ? "" : tag.key().toLowerCase();
                    String value = tag.value() == null ? "" : tag.value().toLowerCase();
                    return key.startsWith("terraform:") || "terraform".equals(key)
                            || ("managedby".equals(key) && "terraform".equals(value));
                });
        if (autoScalingManaged || terraformManaged) {
            throw new IllegalStateException("Auto Scaling or Terraform-managed instances are not resized directly.");
        }
        if ((recommendation != null && isProduction(recommendation.getEnvironment()))
                || isProduction(resource.getEnvironment())
                || hasProductionEnvironmentTag(instance)) {
            throw new IllegalStateException("Production instances are not eligible for resizing.");
        }
    }

    private boolean hasProductionEnvironmentTag(Instance instance) {
        return instance.tags().stream().anyMatch(tag -> {
            if (tag.key() == null || tag.value() == null) return false;
            String key = tag.key().toLowerCase();
            String value = tag.value().trim();
            return ("environment".equals(key) || "env".equals(key)) && isProduction(value);
        });
    }

    private void requireCompatibleTargetType(
            Ec2Client ec2,
            String currentType,
            String targetType,
            String architecture,
            String virtualizationType,
            boolean manual
    ) {
        InstanceType current;
        InstanceType target;
        try {
            current = InstanceType.fromValue(currentType);
            target = InstanceType.fromValue(targetType);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("The approved instance type is invalid.");
        }
        var response = ec2.describeInstanceTypes(DescribeInstanceTypesRequest.builder()
                .instanceTypes(current, target)
                .build());
        Map<String, InstanceTypeInfo> byType = new HashMap<>();
        response.instanceTypes().forEach(info -> byType.put(info.instanceTypeAsString(), info));
        InstanceTypeInfo currentInfo = byType.get(currentType);
        InstanceTypeInfo targetInfo = byType.get(targetType);
        if (currentInfo == null || targetInfo == null) {
            throw new IllegalStateException("AWS does not list both instance types in this region.");
        }
        if (currentInfo.vCpuInfo() == null || targetInfo.vCpuInfo() == null
                || currentInfo.memoryInfo() == null || targetInfo.memoryInfo() == null
                || targetInfo.processorInfo() == null) {
            throw new IllegalStateException("AWS did not return enough instance compatibility details.");
        }

        int currentVcpus = currentInfo.vCpuInfo().defaultVCpus();
        int targetVcpus = targetInfo.vCpuInfo().defaultVCpus();
        long currentMemory = currentInfo.memoryInfo().sizeInMiB();
        long targetMemory = targetInfo.memoryInfo().sizeInMiB();
        boolean sameFamily = instanceFamily(currentType).equals(instanceFamily(targetType));
        boolean validSizeChange = manual
                ? !currentType.equalsIgnoreCase(targetType)
                : !instanceFamily(currentType).startsWith("t")
                        && targetVcpus < currentVcpus && targetMemory < currentMemory;
        if (!sameFamily || !validSizeChange || targetVcpus <= 0 || targetMemory <= 0) {
            throw new IllegalStateException(
                    manual
                            ? "The selected target is not a different size in the same instance family."
                            : "The approved target is not a smaller, same-family instance type."
            );
        }

        boolean architectureSupported = targetInfo.processorInfo()
                .supportedArchitecturesAsStrings().stream()
                .anyMatch(supported -> supported.equalsIgnoreCase(architecture));
        boolean virtualizationSupported = targetInfo.supportedVirtualizationTypesAsStrings().stream()
                .anyMatch(supported -> supported.equalsIgnoreCase(virtualizationType));
        if (!architectureSupported || !virtualizationSupported) {
            throw new IllegalStateException(
                    "The approved target does not support this instance's architecture or virtualization type."
            );
        }
    }

    private String instanceFamily(String type) {
        int separator = type == null ? -1 : type.indexOf('.');
        return separator < 0 ? "" : type.substring(0, separator).toLowerCase();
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

    private boolean equalsIgnoreCase(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }

    private void updateAction(UUID id, String status, String message, boolean finished) {
        actionRepository.findWithAccountById(id).ifPresent(action -> {
            LocalDateTime now = utcNow();
            action.setStatus(status);
            action.setMessage(message);
            action.setUpdatedAt(now);
            if ("PREFLIGHT".equals(status) && action.getStartedAt() == null) {
                action.setStartedAt(now);
            }
            if (finished) {
                action.setFinishedAt(now);
            }
            actionRepository.save(action);
            AwsResource resource = action.getResource() == null
                    ? null
                    : resourceRepository.findWithAccountAndRegionById(action.getResource().getId()).orElse(null);
            String result = "FAILED".equals(status) ? "FAILURE"
                    : "SUCCEEDED".equals(status) ? "SUCCESS" : "IN_PROGRESS";
            auditEventService.record(
                    "CostPilot resize worker",
                    ("MANUAL".equalsIgnoreCase(action.getActionType())
                            ? "EC2_MANUAL_RESIZE_" : "EC2_RESIZE_") + status,
                    result,
                    message,
                    action.getAwsAccount(),
                    resource,
                    action.getRecommendation() == null ? null : action.getRecommendation().getId(),
                    action.getId()
            );
        });
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
