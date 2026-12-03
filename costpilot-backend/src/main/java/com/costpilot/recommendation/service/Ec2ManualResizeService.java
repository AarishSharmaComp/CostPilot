package com.costpilot.recommendation.service;

import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.aws.service.AwsEc2ClientFactory;
import com.costpilot.recommendation.dto.ManualResizeOptionResponse;
import com.costpilot.recommendation.dto.ManualResizeOptionsResponse;
import com.costpilot.recommendation.dto.ManualResizeRequest;
import com.costpilot.recommendation.dto.RecommendationResizeActionResponse;
import com.costpilot.recommendation.entity.RecommendationResizeAction;
import com.costpilot.recommendation.repository.RecommendationResizeActionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DeviceType;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceType;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class Ec2ManualResizeService {

    private static final List<String> ACTIVE_STATUSES = List.of(
            "QUEUED", "PREFLIGHT", "STOPPING", "MODIFYING", "STARTING"
    );

    private final AwsResourceRepository resourceRepository;
    private final RecommendationResizeActionRepository actionRepository;
    private final AwsEc2ClientFactory clientFactory;
    private final AuditEventService auditEventService;

    public Ec2ManualResizeService(
            AwsResourceRepository resourceRepository,
            RecommendationResizeActionRepository actionRepository,
            AwsEc2ClientFactory clientFactory,
            AuditEventService auditEventService
    ) {
        this.resourceRepository = resourceRepository;
        this.actionRepository = actionRepository;
        this.clientFactory = clientFactory;
        this.auditEventService = auditEventService;
    }

    @Transactional(readOnly = true)
    public ManualResizeOptionsResponse getOptions(UUID resourceId) {
        AwsResource resource = loadEc2Resource(resourceId);
        try (Ec2Client ec2 = clientFactory.createClient(
                resource.getAwsAccount(), resource.getRegion().getCode())) {
            Instance instance = describeInstance(ec2, resource.getResourceId());
            requireSafeInstance(resource, instance);
            if (!equalsIgnoreCase(resource.getInstanceType(), instance.instanceTypeAsString())) {
                throw conflict("AWS reports a different instance size. Sync this resource before resizing.");
            }
            List<ManualResizeOptionResponse> compatible = compatibleOptions(ec2, instance);
            ManualResizeOptionResponse current = compatible.stream()
                    .filter(option -> option.instanceType().equalsIgnoreCase(instance.instanceTypeAsString()))
                    .findFirst()
                    .orElseThrow(() -> conflict("AWS did not return the current instance size details."));
            return new ManualResizeOptionsResponse(
                    instance.instanceTypeAsString(),
                    current.vcpus(),
                    current.memoryGiB(),
                    resource.getRegion().getCode(),
                    compatible.stream()
                            .filter(option -> !option.instanceType()
                                    .equalsIgnoreCase(instance.instanceTypeAsString()))
                            .sorted(Comparator.comparingInt(ManualResizeOptionResponse::vcpus)
                                    .thenComparingDouble(ManualResizeOptionResponse::memoryGiB)
                                    .thenComparing(ManualResizeOptionResponse::instanceType))
                            .toList()
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    resizeEligibilityFailureMessage(exception)
            );
        }
    }

    private String resizeEligibilityFailureMessage(RuntimeException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof AwsServiceException awsException) {
                String errorCode = awsException.awsErrorDetails() == null
                        ? "" : awsException.awsErrorDetails().errorCode();
                if ("AccessDenied".equalsIgnoreCase(errorCode)
                        || "UnauthorizedOperation".equalsIgnoreCase(errorCode)) {
                    return "AWS denied the resize eligibility check. Confirm the CostPilot role allows "
                            + "ec2:DescribeInstances and ec2:DescribeInstanceTypes, and check for a permissions "
                            + "boundary, session policy, or organization SCP. No resize was started.";
                }
                if (errorCode != null && !errorCode.isBlank()) {
                    return "AWS rejected the resize eligibility check (" + errorCode
                            + "). Check the CostPilot role, region, and EC2 access. No resize was started.";
                }
            }
            if (cause instanceof SdkClientException) {
                return "CostPilot could not connect to AWS or obtain credentials for this account. "
                        + "Check the account role configuration. No resize was started.";
            }
            cause = cause.getCause();
        }
        return "AWS could not verify safe resize options for this instance. Check the backend error and AWS "
                + "role configuration. No resize was started.";
    }

    @Transactional
    public RecommendationResizeActionResponse queue(
            UUID resourceId,
            String actor,
            ManualResizeRequest request
    ) {
        if (request == null || !Boolean.TRUE.equals(request.confirmImpact())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Confirm that the instance will be stopped and that the size change may affect availability and cost."
            );
        }
        String requestedType = request.targetInstanceType() == null
                ? "" : request.targetInstanceType().trim();
        if (requestedType.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an EC2 instance size.");
        }
        rejectActiveAction(resourceId);
        AwsResource resource = loadEc2Resource(resourceId);

        try (Ec2Client ec2 = clientFactory.createClient(
                resource.getAwsAccount(), resource.getRegion().getCode())) {
            Instance instance = describeInstance(ec2, resource.getResourceId());
            requireSafeInstance(resource, instance);
            String currentType = instance.instanceTypeAsString();
            if (!equalsIgnoreCase(resource.getInstanceType(), currentType)) {
                throw conflict("AWS reports a different instance size. Sync this resource before resizing.");
            }
            ManualResizeOptionResponse target = compatibleOptions(ec2, instance).stream()
                    .filter(option -> option.instanceType().equalsIgnoreCase(requestedType))
                    .findFirst()
                    .orElseThrow(() -> conflict(
                            "Choose a currently compatible size in the instance's existing family."));

            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            RecommendationResizeAction action = new RecommendationResizeAction();
            action.setActionType("MANUAL");
            action.setAwsAccount(resource.getAwsAccount());
            action.setResource(resource);
            action.setInstanceId(resource.getResourceId());
            action.setRegionCode(resource.getRegion().getCode());
            action.setCurrentInstanceType(currentType);
            action.setTargetInstanceType(target.instanceType());
            action.setStatus("QUEUED");
            action.setMessage("Manual size change queued. CostPilot will recheck the instance before making any AWS changes.");
            action.setDecidedBy(actor == null || actor.isBlank() ? "ADMIN" : actor.trim());
            action.setDecisionNote(limitNote(request.note()));
            action.setImpactConfirmed(true);
            action.setDecisionAt(now);
            action.setCreatedAt(now);
            action.setUpdatedAt(now);
            RecommendationResizeAction saved = actionRepository.save(action);
            auditEventService.record(
                    actor,
                    "MANUAL_RESIZE_QUEUED",
                    "SUCCESS",
                    "Manually requested EC2 resize from " + currentType + " to "
                            + target.instanceType() + "; queued for preflight.",
                    resource.getAwsAccount(),
                    resource,
                    null,
                    saved.getId()
            );
            return toResponse(saved);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AWS could not verify or queue this resize. No size change was started."
            );
        }
    }

    @Transactional(readOnly = true)
    public RecommendationResizeActionResponse getAction(UUID actionId) {
        RecommendationResizeAction action = actionRepository.findWithAccountById(actionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Resize action not found."));
        return toResponse(action);
    }

    @Transactional(readOnly = true)
    public RecommendationResizeActionResponse getLatestManualAction(UUID resourceId) {
        loadEc2Resource(resourceId);
        return actionRepository.findFirstByResource_IdAndActionTypeOrderByCreatedAtDesc(resourceId, "MANUAL")
                .map(this::toResponse)
                .orElse(null);
    }

    private AwsResource loadEc2Resource(UUID resourceId) {
        AwsResource resource = resourceRepository.findWithAccountAndRegionById(resourceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "EC2 resource not found."));
        if (!"EC2".equalsIgnoreCase(resource.getServiceName())
                || !"INSTANCE".equalsIgnoreCase(resource.getResourceType())
                || resource.getAwsAccount() == null
                || resource.getRegion() == null
                || resource.getRegion().getCode() == null
                || resource.getResourceId() == null) {
            throw conflict("Manual resizing is available only for discovered EC2 instances with an AWS account and region.");
        }
        return resource;
    }

    private void rejectActiveAction(UUID resourceId) {
        if (actionRepository.existsByResource_IdAndStatusIn(resourceId, ACTIVE_STATUSES)) {
            throw conflict("A resize is already queued or running for this instance.");
        }
    }

    private Instance describeInstance(Ec2Client ec2, String instanceId) {
        return ec2.describeInstances(DescribeInstancesRequest.builder().instanceIds(instanceId).build())
                .reservations().stream()
                .flatMap(reservation -> reservation.instances().stream())
                .filter(instance -> instanceId.equals(instance.instanceId()))
                .findFirst()
                .orElseThrow(() -> conflict("AWS no longer returns this EC2 instance."));
    }

    private void requireSafeInstance(AwsResource resource, Instance instance) {
        if (!"running".equalsIgnoreCase(instance.state().nameAsString())) {
            throw conflict("The EC2 instance must be running before it can be resized.");
        }
        if (instance.rootDeviceType() != DeviceType.EBS) {
            throw conflict("Only EBS-backed EC2 instances are supported.");
        }
        if (instance.instanceLifecycleAsString() != null && !instance.instanceLifecycleAsString().isBlank()) {
            throw conflict("Spot and other non-standard EC2 lifecycles cannot be manually resized.");
        }
        boolean resizeTag = instance.tags().stream()
                .anyMatch(tag -> "CostPilotResize".equals(tag.key()) && "true".equalsIgnoreCase(tag.value()));
        if (!resizeTag) {
            throw conflict("Add the CostPilotResize=true tag to this instance before requesting a resize.");
        }
        boolean autoScaling = instance.tags().stream()
                .anyMatch(tag -> "aws:autoscaling:groupname".equalsIgnoreCase(tag.key()));
        boolean terraform = Boolean.TRUE.equals(resource.getTerraformManaged())
                || instance.tags().stream().anyMatch(tag -> {
                    String key = tag.key() == null ? "" : tag.key().toLowerCase();
                    String value = tag.value() == null ? "" : tag.value().toLowerCase();
                    return key.startsWith("terraform:") || "terraform".equals(key)
                            || ("managedby".equals(key) && "terraform".equals(value));
                });
        if (autoScaling || terraform) {
            throw conflict("Auto Scaling or Terraform-managed instances cannot be resized directly.");
        }
        if (isProduction(resource.getEnvironment()) || hasProductionEnvironmentTag(instance)) {
            throw conflict("Production instances are not eligible for manual resizing in this workflow.");
        }
    }

    private List<ManualResizeOptionResponse> compatibleOptions(Ec2Client ec2, Instance instance) {
        String currentType = instance.instanceTypeAsString();
        String family = instanceFamily(currentType);
        if (family.isBlank() || instance.architectureAsString() == null
                || instance.virtualizationTypeAsString() == null) {
            throw conflict("AWS did not return enough instance details to select a compatible size.");
        }

        List<InstanceTypeInfo> types = new ArrayList<>();
        String nextToken = null;
        do {
            var response = ec2.describeInstanceTypes(DescribeInstanceTypesRequest.builder()
                    .filters(Filter.builder().name("instance-type").values(family + ".*").build())
                    .maxResults(100)
                    .nextToken(nextToken)
                    .build());
            types.addAll(response.instanceTypes());
            nextToken = response.nextToken();
        } while (nextToken != null && !nextToken.isBlank());

        Map<String, InstanceTypeInfo> byType = new HashMap<>();
        types.forEach(info -> byType.put(info.instanceTypeAsString(), info));
        if (!byType.containsKey(currentType)) {
            throw conflict("AWS did not return the current instance type's compatibility details.");
        }
        return types.stream()
                .filter(info -> info.instanceTypeAsString() != null
                        && family.equalsIgnoreCase(instanceFamily(info.instanceTypeAsString())))
                .filter(info -> info.vCpuInfo() != null && info.vCpuInfo().defaultVCpus() > 0
                        && info.memoryInfo() != null && info.memoryInfo().sizeInMiB() > 0
                        && info.processorInfo() != null)
                .filter(info -> info.processorInfo().supportedArchitecturesAsStrings().stream()
                        .anyMatch(supported -> supported.equalsIgnoreCase(instance.architectureAsString())))
                .filter(info -> info.supportedVirtualizationTypesAsStrings().stream()
                        .anyMatch(supported -> supported.equalsIgnoreCase(instance.virtualizationTypeAsString())))
                .map(info -> new ManualResizeOptionResponse(
                        info.instanceTypeAsString(),
                        info.vCpuInfo().defaultVCpus(),
                        info.memoryInfo().sizeInMiB() / 1024.0
                ))
                .toList();
    }

    private boolean hasProductionEnvironmentTag(Instance instance) {
        return instance.tags().stream().anyMatch(tag -> {
            if (tag.key() == null || tag.value() == null) return false;
            String key = tag.key().toLowerCase();
            return ("environment".equals(key) || "env".equals(key)) && isProduction(tag.value());
        });
    }

    private boolean isProduction(String environment) {
        return environment != null && ("prod".equalsIgnoreCase(environment.trim())
                || "production".equalsIgnoreCase(environment.trim()));
    }

    private String instanceFamily(String instanceType) {
        int separator = instanceType == null ? -1 : instanceType.indexOf('.');
        return separator < 0 ? "" : instanceType.substring(0, separator).toLowerCase();
    }

    private boolean equalsIgnoreCase(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }

    private String limitNote(String note) {
        if (note == null || note.isBlank()) return "Manual EC2 resize requested by user.";
        String trimmed = note.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }

    private RecommendationResizeActionResponse toResponse(RecommendationResizeAction action) {
        return new RecommendationResizeActionResponse(
                action.getId(),
                action.getRecommendation() == null ? null : action.getRecommendation().getId(),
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

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
