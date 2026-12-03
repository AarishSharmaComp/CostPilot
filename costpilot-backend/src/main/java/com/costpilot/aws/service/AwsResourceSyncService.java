package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsAccountRegion;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.entity.ResourceTag;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsAccountRegionRepository;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.aws.repository.ResourceTagRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.Instance;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.JsonProcessingException;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.costpilot.aws.service.Ec2InstanceSpecificationService;

import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class AwsResourceSyncService {

    private final AwsAccountRepository awsAccountRepository;
    private final AwsAccountRegionRepository awsAccountRegionRepository;
    private final AwsResourceRepository awsResourceRepository;
    private final ResourceTagRepository resourceTagRepository;
    private final AwsEc2ClientFactory awsEc2ClientFactory;
    private final CloudTrailService cloudTrailService;
    private final Ec2InstanceSpecificationService ec2InstanceSpecificationService;
    private final ObjectMapper objectMapper = new ObjectMapper();

        public AwsResourceSyncService(
                AwsAccountRepository awsAccountRepository,
                AwsAccountRegionRepository awsAccountRegionRepository,
                AwsResourceRepository awsResourceRepository,
                ResourceTagRepository resourceTagRepository,
                AwsEc2ClientFactory awsEc2ClientFactory,
                CloudTrailService cloudTrailService,
                Ec2InstanceSpecificationService ec2InstanceSpecificationService
        ) {
        this.awsAccountRepository = awsAccountRepository;
        this.awsAccountRegionRepository = awsAccountRegionRepository;
        this.awsResourceRepository = awsResourceRepository;
        this.resourceTagRepository = resourceTagRepository;
        this.awsEc2ClientFactory = awsEc2ClientFactory;
        this.cloudTrailService = cloudTrailService;
        this.ec2InstanceSpecificationService = ec2InstanceSpecificationService;
        }

    @Transactional
    public int syncEc2Resources(UUID awsAccountId) {

        AwsAccount awsAccount = awsAccountRepository.findById(awsAccountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "AWS account not found"
                ));

        var activeRegions = awsAccountRegionRepository
                .findByAwsAccount_IdAndEnabledTrueOrderByAwsRegion_Code(awsAccountId);

        if (activeRegions.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "No enabled AWS regions are configured for this account. "
                            + "Discover and enable regions before synchronizing resources."
            );
        }

        int synchronizedCount = 0;

        for (AwsAccountRegion accountRegion : activeRegions) {

        AwsRegion awsRegion = accountRegion.getAwsRegion();

        String regionCode = awsRegion.getCode();

        Ec2Client ec2Client =
                awsEc2ClientFactory.createClient(awsAccount, regionCode);

        CloudTrailClient cloudTrailClient =
                awsEc2ClientFactory.createCloudTrailClient(awsAccount, regionCode);

            try {

                DescribeInstancesRequest request =
                        DescribeInstancesRequest.builder()
                                .build();

                var paginator =
                        ec2Client.describeInstancesPaginator(request);

                for (var response : paginator) {

                    for (var reservation : response.reservations()) {

                        for (Instance instance : reservation.instances()) {

                            AwsResource resource =
                                    awsResourceRepository
                                            .findByAwsAccount_IdAndResourceId(
                                                    awsAccountId,
                                                    instance.instanceId()
                                            )
                                            .orElseGet(AwsResource::new);

                            resource.setAwsAccount(awsAccount);
                            resource.setRegion(awsRegion);

                            resource.setResourceId(
                                    instance.instanceId()
                            );

                            resource.setResourceArn(
                                    "arn:aws:ec2:"
                                            + regionCode
                                            + ":"
                                            + awsAccount.getAccountId()
                                            + ":instance/"
                                            + instance.instanceId()
                            );

                            resource.setResourceName(
                                    instance.tags()
                                            .stream()
                                            .filter(tag ->
                                                    "Name".equals(tag.key()))
                                            .map(tag -> tag.value())
                                            .findFirst()
                                            .orElse(null)
                            );

                            resource.setServiceName("EC2");

                            resource.setResourceType("INSTANCE");

                            resource.setStatus(
                                    instance.state() != null
                                            ? instance.state().nameAsString()
                                            : null
                            );

                            String instanceType = instance.instanceTypeAsString();
                            resource.setInstanceType(instanceType);

                            String availabilityZone = instance.placement() == null
                                    ? null
                                    : instance.placement().availabilityZone();
                            // Clear a previous value when AWS no longer returns it;
                            // keeping a stale AZ would misstate the current snapshot.
                            resource.setAvailabilityZone(availabilityZone);

                            resource.setTerraformManaged(false);

                            resource.setTerraformAddress(null);

                            // Merge into the existing JSON document so metadata owned
                            // by other features survives each inventory refresh.
                            Map<String, Object> metadata = readExistingMetadata(
                                    resource.getMetadata()
                            );
                            metadata.put(
                                    Ec2InstanceSnapshot.METADATA_KEY,
                                    Ec2InstanceSnapshot.from(instance, regionCode)
                            );

                            // A nullable instance type is a valid incomplete AWS
                            // response. Do not make a lookup with null or invent
                            // specifications; the snapshot validator will reject it.
                            if (instanceType != null && !instanceType.isBlank()) {
                                var specification =
                                        ec2InstanceSpecificationService.getInstanceSpecification(
                                                awsAccount,
                                                regionCode,
                                                instanceType
                                        );

                                Map<String, Object> ec2Specifications =
                                        new LinkedHashMap<>();
                                ec2Specifications.put("instanceType", instanceType);
                                ec2Specifications.put(
                                        "vCPUs",
                                        ec2InstanceSpecificationService
                                                .getVCpuCount(specification)
                                );
                                ec2Specifications.put(
                                        "memoryGiB",
                                        ec2InstanceSpecificationService
                                                .getMemoryInGiB(specification)
                                );
                                ec2Specifications.put(
                                        "supportedArchitectures",
                                        ec2InstanceSpecificationService
                                                .getSupportedArchitectures(specification)
                                );
                                ec2Specifications.put(
                                        "instanceFamily",
                                        ec2InstanceSpecificationService
                                                .getInstanceFamily(specification)
                                );

                                // Replace type-specific data on a confirmed type
                                // change, while retaining it if AWS omits the type.
                                metadata.put("ec2Specifications", ec2Specifications);
                            }

                            try {
                                resource.setMetadata(
                                        objectMapper.writeValueAsString(metadata)
                                );
                            } catch (JsonProcessingException e) {
                                throw new IllegalStateException(
                                        "Failed to serialize EC2 resource metadata",
                                        e
                                );
                            }

                            if (instance.launchTime() != null) {

                                resource.setLaunchTime(
                                        LocalDateTime.ofInstant(
                                                instance.launchTime(),
                                                ZoneOffset.UTC
                                        )
                                );
                            }

                            LocalDateTime now =
                                    LocalDateTime.now();

                            if (resource.getDiscoveredAt() == null) {

                                resource.setDiscoveredAt(now);
                            }

                            resource.setUpdatedAt(now);

                            AwsResource savedResource =
                                    awsResourceRepository.save(resource);

                            resourceTagRepository.deleteByResource_Id(savedResource.getId());
resourceTagRepository.flush();

                            instance.tags().forEach(tag -> {

                                ResourceTag resourceTag =
                                        new ResourceTag();

                                resourceTag.setResource(
                                        savedResource
                                );

                                resourceTag.setKey(
                                        tag.key()
                                );

                                resourceTag.setValue(
                                        tag.value()
                                );

                                resourceTagRepository.save(
                                        resourceTag
                                );
                            });

                            synchronizedCount++;
                        }
                    }
                }

                        } finally {
                ec2Client.close();
            }

            try {
                syncTerminatedInstances(
                        awsAccountId,
                        regionCode,
                        cloudTrailClient
                );
            } finally {
                cloudTrailClient.close();
            }
        }

        LocalDateTime now = LocalDateTime.now();

        awsAccount.setLastSyncedAt(now);
        awsAccount.setUpdatedAt(now);

        awsAccountRepository.save(awsAccount);

        return synchronizedCount;
    }

    private Map<String, Object> readExistingMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return new LinkedHashMap<>();
        }

        try {
            Map<String, Object> existing = objectMapper.readValue(
                    metadataJson,
                    new TypeReference<Map<String, Object>>() {}
            );
            if (existing == null) {
                throw new IllegalStateException(
                        "Existing EC2 resource metadata must be a JSON object"
                );
            }
            return new LinkedHashMap<>(existing);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Failed to read existing EC2 resource metadata",
                    e
            );
        }
    }

    private int syncTerminatedInstances(
        UUID awsAccountId,
        String regionCode,
        CloudTrailClient cloudTrailClient) {

    int updatedCount = 0;

    var terminationEvents =
            cloudTrailService.findTerminationEvents(cloudTrailClient);

    for (var event : terminationEvents) {

        if (!awsAccountRepository.existsById(awsAccountId)) {
            throw new IllegalStateException("AWS account no longer exists");
        }

        var resourceOptional =
                awsResourceRepository
                        .findByAwsAccount_IdAndResourceId(
                                awsAccountId,
                                event.instanceId()
                        );

        if (resourceOptional.isEmpty()) {
            continue;
        }

        AwsResource resource = resourceOptional.get();

        if (resource.getRegion() == null
                || !regionCode.equals(resource.getRegion().getCode())) {
            continue;
        }

        if (!awsAccountRepository.findById(awsAccountId)
                .map(account -> account.getAccountId()
                        .equals(event.accountId()))
                .orElse(false)) {
            continue;
        }

        if (!regionCode.equals(event.region())) {
            continue;
        }

        if (resource.getLaunchTime() != null
                && event.eventTime().isBefore(
                        resource.getLaunchTime().toInstant(ZoneOffset.UTC))) {
            continue;
        }

        if (!"terminated".equalsIgnoreCase(resource.getStatus())) {
            resource.setStatus("terminated");
            resource.setUpdatedAt(LocalDateTime.now());
            awsResourceRepository.save(resource);
            updatedCount++;
        }
    }

    System.out.println(
        "CloudTrail reconciliation: region=" + regionCode
                + ", terminated records updated=" + updatedCount
);

return updatedCount;
}
    
}
