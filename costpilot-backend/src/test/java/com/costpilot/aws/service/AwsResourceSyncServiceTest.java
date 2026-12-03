package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsAccountRegion;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsAccountRegionRepository;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.aws.repository.ResourceTagRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.ArchitectureType;
import software.amazon.awssdk.services.ec2.model.ArchitectureValues;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.InstanceType;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;
import software.amazon.awssdk.services.ec2.model.MemoryInfo;
import software.amazon.awssdk.services.ec2.model.PlatformValues;
import software.amazon.awssdk.services.ec2.model.Placement;
import software.amazon.awssdk.services.ec2.model.ProcessorInfo;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.Tenancy;
import software.amazon.awssdk.services.ec2.model.VCpuInfo;
import software.amazon.awssdk.services.ec2.model.VirtualizationType;
import software.amazon.awssdk.services.ec2.paginators.DescribeInstancesIterable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AwsResourceSyncServiceTest {

    private static final UUID ACCOUNT_ID =
            UUID.fromString("72dfdaf4-4e08-4589-bbae-25e02d051475");
    private static final String REGION = "us-east-1";
    private static final String INSTANCE_ID = "i-0123456789abcdef0";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void syncPersistsSpecificationsAndPreservesExistingMetadata() throws Exception {
        Fixture fixture = createFixture(specificationsResponse());
        AwsResource existingResource = new AwsResource();
        existingResource.setMetadata(
                "{\"owner\":\"platform\",\"custom\":{\"keep\":true}}"
        );
        when(fixture.resourceRepository.findByAwsAccount_IdAndResourceId(
                ACCOUNT_ID, INSTANCE_ID
        )).thenReturn(Optional.of(existingResource));
        stubInstancePage(fixture.ec2Client);

        int syncedCount = fixture.syncService.syncEc2Resources(ACCOUNT_ID);

        assertEquals(1, syncedCount);
        verify(fixture.accountRegionRepository)
                .findByAwsAccount_IdAndEnabledTrueOrderByAwsRegion_Code(ACCOUNT_ID);
        verify(fixture.resourceRepository).save(existingResource);

        JsonNode metadata = objectMapper.readTree(existingResource.getMetadata());
        assertEquals("platform", metadata.path("owner").asText());
        assertTrue(metadata.path("custom").path("keep").asBoolean());
        assertEquals(2, metadata.path("ec2Specifications").path("vCPUs").asInt());
        assertEquals(
                8.0,
                metadata.path("ec2Specifications").path("memoryGiB").asDouble(),
                0.0
        );
        assertEquals(
                "x86_64",
                metadata.path("ec2Specifications")
                        .path("supportedArchitectures").get(0).asText()
        );
        assertEquals(
                "arm64",
                metadata.path("ec2Specifications")
                        .path("supportedArchitectures").get(1).asText()
        );
        assertEquals(
                "t3",
                metadata.path("ec2Specifications").path("instanceFamily").asText()
        );
        assertEquals(
                "t3.large",
                metadata.path("ec2Specifications").path("instanceType").asText()
        );
        assertTrue(metadata.has("ec2Specifications"));

        JsonNode snapshot = metadata.path(Ec2InstanceSnapshot.METADATA_KEY);
        assertEquals(Ec2InstanceSnapshot.CURRENT_SCHEMA_VERSION,
                snapshot.path("schemaVersion").asInt());
        assertEquals("x86_64", snapshot.path("architecture").asText());
        assertEquals("ami-0123456789abcdef0", snapshot.path("amiId").asText());
        assertEquals("windows", snapshot.path("platform").asText());
        assertEquals("Windows", snapshot.path("platformDetails").asText());
        assertEquals("default", snapshot.path("tenancy").asText());
        assertEquals("hvm", snapshot.path("virtualizationType").asText());
        assertEquals(REGION + "a", snapshot.path("availabilityZone").asText());
        assertEquals("t3.large", snapshot.path("instanceType").asText());
        assertEquals(REGION, snapshot.path("region").asText());
        assertTrue(Ec2InstanceSnapshot.readFromMetadata(
                existingResource.getMetadata(), objectMapper
        ).orElseThrow().isCompatibilityReady());
    }

    @Test
    void syncWritesNullForMissingOptionalAwsFieldsWithoutFailing() throws Exception {
        Fixture fixture = createFixture(specificationsResponse());
        AwsResource existingResource = new AwsResource();
        existingResource.setAvailabilityZone(REGION + "a");
        existingResource.setMetadata(
                "{\"owner\":\"platform\",\"custom\":{\"keep\":true}}"
        );
        when(fixture.resourceRepository.findByAwsAccount_IdAndResourceId(
                ACCOUNT_ID, INSTANCE_ID
        )).thenReturn(Optional.of(existingResource));

        Instance instanceWithMissingFields = Instance.builder()
                .instanceId(INSTANCE_ID)
                .instanceType(InstanceType.T3_LARGE)
                .state(InstanceState.builder().name(InstanceStateName.RUNNING).build())
                .build();
        stubInstancePage(fixture.ec2Client, instanceWithMissingFields);

        assertEquals(1, fixture.syncService.syncEc2Resources(ACCOUNT_ID));

        JsonNode metadata = objectMapper.readTree(existingResource.getMetadata());
        JsonNode snapshot = metadata.path(Ec2InstanceSnapshot.METADATA_KEY);
        assertTrue(snapshot.has("architecture"));
        assertTrue(snapshot.path("architecture").isNull());
        assertTrue(snapshot.has("amiId"));
        assertTrue(snapshot.path("amiId").isNull());
        assertTrue(snapshot.path("platform").isNull());
        assertTrue(snapshot.path("platformDetails").isNull());
        assertTrue(snapshot.path("tenancy").isNull());
        assertTrue(snapshot.path("virtualizationType").isNull());
        assertTrue(snapshot.path("availabilityZone").isNull());
        assertEquals(REGION, snapshot.path("region").asText());
        assertTrue(metadata.path("custom").path("keep").asBoolean());
        assertNull(existingResource.getAvailabilityZone());
        assertFalse(Ec2InstanceSnapshot.readFromMetadata(
                existingResource.getMetadata(), objectMapper
        ).orElseThrow().isCompatibilityReady());
    }

    @Test
    void syncHandlesNullInstanceTypeAndPreservesLastKnownSpecifications()
            throws Exception {
        Fixture fixture = createFixture(specificationsResponse());
        AwsResource existingResource = new AwsResource();
        existingResource.setMetadata(
                "{\"owner\":\"platform\",\"ec2Specifications\":{"
                        + "\"instanceType\":\"t3.large\",\"vCPUs\":2,"
                        + "\"memoryGiB\":8.0,\"supportedArchitectures\":[\"x86_64\"],"
                        + "\"instanceFamily\":\"t3\"}}"
        );
        when(fixture.resourceRepository.findByAwsAccount_IdAndResourceId(
                ACCOUNT_ID, INSTANCE_ID
        )).thenReturn(Optional.of(existingResource));

        Instance instanceWithoutType = Instance.builder()
                .instanceId(INSTANCE_ID)
                .state(InstanceState.builder().name(InstanceStateName.RUNNING).build())
                .build();
        stubInstancePage(fixture.ec2Client, instanceWithoutType);

        assertEquals(1, fixture.syncService.syncEc2Resources(ACCOUNT_ID));

        JsonNode metadata = objectMapper.readTree(existingResource.getMetadata());
        JsonNode snapshot = metadata.path(Ec2InstanceSnapshot.METADATA_KEY);
        assertTrue(snapshot.path("instanceType").isNull());
        assertFalse(Ec2InstanceSnapshot.readFromMetadata(
                existingResource.getMetadata(), objectMapper
        ).orElseThrow().isCompatibilityReady());
        assertEquals("t3.large",
                metadata.path("ec2Specifications").path("instanceType").asText());
        assertEquals(2, metadata.path("ec2Specifications").path("vCPUs").asInt());
        assertEquals(8.0,
                metadata.path("ec2Specifications").path("memoryGiB").asDouble(), 0.0);
        assertEquals("x86_64", metadata.path("ec2Specifications")
                .path("supportedArchitectures").get(0).asText());
        assertEquals("t3",
                metadata.path("ec2Specifications").path("instanceFamily").asText());
        verify(fixture.ec2Client, never())
                .describeInstanceTypes(any(DescribeInstanceTypesRequest.class));
    }

    @Test
    void syncRefreshesSnapshotAndTypeSpecificationsAfterConfigurationChange()
            throws Exception {
        AwsResource existingResource = new AwsResource();
        existingResource.setMetadata(
                "{\"owner\":\"platform\",\"custom\":{\"keep\":true}}"
        );

        Fixture firstSync = createFixture(specificationsResponse(
                InstanceType.T3_LARGE,
                8192L,
                ArchitectureType.X86_64
        ));
        when(firstSync.resourceRepository.findByAwsAccount_IdAndResourceId(
                ACCOUNT_ID, INSTANCE_ID
        )).thenReturn(Optional.of(existingResource));
        stubInstancePage(firstSync.ec2Client, completeInstance(
                InstanceType.T3_LARGE,
                ArchitectureValues.X86_64,
                "ami-x86",
                Tenancy.DEFAULT,
                REGION + "a"
        ));
        firstSync.syncService.syncEc2Resources(ACCOUNT_ID);

        Fixture secondSync = createFixture(specificationsResponse(
                InstanceType.R6_G_LARGE,
                16384L,
                ArchitectureType.ARM64
        ));
        when(secondSync.resourceRepository.findByAwsAccount_IdAndResourceId(
                ACCOUNT_ID, INSTANCE_ID
        )).thenReturn(Optional.of(existingResource));
        stubInstancePage(secondSync.ec2Client, completeInstance(
                InstanceType.R6_G_LARGE,
                ArchitectureValues.ARM64,
                "ami-arm64",
                Tenancy.DEDICATED,
                REGION + "b"
        ));
        secondSync.syncService.syncEc2Resources(ACCOUNT_ID);

        JsonNode metadata = objectMapper.readTree(existingResource.getMetadata());
        JsonNode snapshot = metadata.path(Ec2InstanceSnapshot.METADATA_KEY);
        assertEquals("arm64", snapshot.path("architecture").asText());
        assertEquals("ami-arm64", snapshot.path("amiId").asText());
        assertEquals("dedicated", snapshot.path("tenancy").asText());
        assertEquals(REGION + "b", snapshot.path("availabilityZone").asText());
        assertEquals("r6g.large", snapshot.path("instanceType").asText());
        assertEquals("r6g.large",
                metadata.path("ec2Specifications").path("instanceType").asText());
        assertEquals(16.0,
                metadata.path("ec2Specifications").path("memoryGiB").asDouble(), 0.0);
        assertEquals("r6g",
                metadata.path("ec2Specifications").path("instanceFamily").asText());
        assertTrue(metadata.path("custom").path("keep").asBoolean());
    }

    @Test
    void specificationAccessDeniedFailsSyncWithoutSavingResource() {
        Ec2Exception accessDenied = (Ec2Exception) Ec2Exception.builder()
                .message("AccessDenied for ec2:DescribeInstanceTypes")
                .statusCode(403)
                .build();
        Fixture fixture = createFixture(null);
        AwsResource existingResource = new AwsResource();
        existingResource.setMetadata("{\"owner\":\"platform\"}");
        when(fixture.resourceRepository.findByAwsAccount_IdAndResourceId(
                ACCOUNT_ID, INSTANCE_ID
        )).thenReturn(Optional.of(existingResource));
        when(fixture.ec2Client.describeInstanceTypes(
                any(DescribeInstanceTypesRequest.class)
        )).thenThrow(accessDenied);
        stubInstancePage(fixture.ec2Client);

        Ec2Exception thrown = assertThrows(
                Ec2Exception.class,
                () -> fixture.syncService.syncEc2Resources(ACCOUNT_ID)
        );

        assertSame(accessDenied, thrown);
        assertEquals("{\"owner\":\"platform\"}", existingResource.getMetadata());
        verify(fixture.resourceRepository, never()).save(any(AwsResource.class));
        verify(fixture.accountRepository, never()).save(any(AwsAccount.class));
    }

    @Test
    void syncFailsClearlyWhenTheSelectedAccountHasNoEnabledRegions() {
        Fixture fixture = createFixture(specificationsResponse());
        // This account has only disabled/stale mappings, so its enabled-only query is empty.
        when(fixture.accountRegionRepository
                .findByAwsAccount_IdAndEnabledTrueOrderByAwsRegion_Code(ACCOUNT_ID))
                .thenReturn(List.of());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> fixture.syncService.syncEc2Resources(ACCOUNT_ID)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(fixture.accountRegionRepository)
                .findByAwsAccount_IdAndEnabledTrueOrderByAwsRegion_Code(ACCOUNT_ID);
        verify(fixture.clientFactory, never())
                .createClient(any(AwsAccount.class), org.mockito.ArgumentMatchers.anyString());
        verify(fixture.ec2Client, never())
                .describeInstancesPaginator(any(DescribeInstancesRequest.class));
    }

    private Fixture createFixture(DescribeInstanceTypesResponse specificationResponse) {
        AwsAccountRepository accountRepository = mock(AwsAccountRepository.class);
        AwsAccountRegionRepository accountRegionRepository =
                mock(AwsAccountRegionRepository.class);
        AwsResourceRepository resourceRepository = mock(AwsResourceRepository.class);
        ResourceTagRepository tagRepository = mock(ResourceTagRepository.class);
        AwsEc2ClientFactory clientFactory = mock(AwsEc2ClientFactory.class);
        CloudTrailService cloudTrailService = mock(CloudTrailService.class);
        Ec2Client ec2Client = mock(Ec2Client.class);
        CloudTrailClient cloudTrailClient = mock(CloudTrailClient.class);

        AwsAccount account = new AwsAccount();
        account.setId(ACCOUNT_ID);
        account.setAccountId("123456789012");
        account.setRoleArn("arn:aws:iam::123456789012:role/CostPilotReadRole");
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

        AwsRegion region = new AwsRegion();
        region.setCode(REGION);
        AwsAccountRegion accountRegion = new AwsAccountRegion();
        accountRegion.setAwsAccount(account);
        accountRegion.setAwsRegion(region);
        accountRegion.setEnabled(true);
        when(accountRegionRepository
                .findByAwsAccount_IdAndEnabledTrueOrderByAwsRegion_Code(ACCOUNT_ID))
                .thenReturn(List.of(accountRegion));

        when(clientFactory.createClient(any(AwsAccount.class), org.mockito.ArgumentMatchers.eq(REGION)))
                .thenReturn(ec2Client);
        when(clientFactory.createCloudTrailClient(
                any(AwsAccount.class), org.mockito.ArgumentMatchers.eq(REGION)
        )).thenReturn(cloudTrailClient);
        when(cloudTrailService.findTerminationEvents(cloudTrailClient))
                .thenReturn(List.of());
        when(resourceRepository.save(any(AwsResource.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        if (specificationResponse != null) {
            when(ec2Client.describeInstanceTypes(
                    any(DescribeInstanceTypesRequest.class)
            )).thenReturn(specificationResponse);
        }

        Ec2InstanceSpecificationService specificationService =
                new Ec2InstanceSpecificationService(clientFactory);
        AwsResourceSyncService syncService = new AwsResourceSyncService(
                accountRepository,
                accountRegionRepository,
                resourceRepository,
                tagRepository,
                clientFactory,
                cloudTrailService,
                specificationService
        );

        return new Fixture(
                accountRepository,
                accountRegionRepository,
                resourceRepository,
                clientFactory,
                ec2Client,
                syncService
        );
    }

    private void stubInstancePage(Ec2Client ec2Client) {
        stubInstancePage(ec2Client, completeInstance(
                InstanceType.T3_LARGE,
                ArchitectureValues.X86_64,
                "ami-0123456789abcdef0",
                Tenancy.DEFAULT,
                REGION + "a"
        ));
    }

    private void stubInstancePage(Ec2Client ec2Client, Instance instance) {
        DescribeInstancesResponse page = DescribeInstancesResponse.builder()
                .reservations(Reservation.builder().instances(instance).build())
                .build();
        DescribeInstancesIterable paginator = mock(DescribeInstancesIterable.class);
        when(ec2Client.describeInstancesPaginator(any(DescribeInstancesRequest.class)))
                .thenReturn(paginator);
        when(paginator.iterator()).thenReturn(List.of(page).iterator());
    }

    private Instance completeInstance(
            InstanceType instanceType,
            ArchitectureValues architecture,
            String imageId,
            Tenancy tenancy,
            String availabilityZone
    ) {
        return Instance.builder()
                .instanceId(INSTANCE_ID)
                .instanceType(instanceType)
                .state(InstanceState.builder().name(InstanceStateName.RUNNING).build())
                .architecture(architecture)
                .imageId(imageId)
                .platform(PlatformValues.WINDOWS)
                .platformDetails("Windows")
                .virtualizationType(VirtualizationType.HVM)
                .placement(Placement.builder()
                        .availabilityZone(availabilityZone)
                        .tenancy(tenancy)
                        .build())
                .launchTime(Instant.parse("2025-01-01T00:00:00Z"))
                .tags(Tag.builder().key("Name").value("worker").build())
                .build();
    }

    private DescribeInstanceTypesResponse specificationsResponse() {
        return specificationsResponse(
                InstanceType.T3_LARGE,
                8192L,
                ArchitectureType.X86_64,
                ArchitectureType.ARM64
        );
    }

    private DescribeInstanceTypesResponse specificationsResponse(
            InstanceType instanceType,
            long memoryMiB,
            ArchitectureType... architectures
    ) {
        InstanceTypeInfo specification = InstanceTypeInfo.builder()
                .instanceType(instanceType)
                .vCpuInfo(VCpuInfo.builder().defaultVCpus(2).build())
                .memoryInfo(MemoryInfo.builder().sizeInMiB(memoryMiB).build())
                .processorInfo(ProcessorInfo.builder()
                        .supportedArchitectures(architectures)
                        .build())
                .build();
        return DescribeInstanceTypesResponse.builder()
                .instanceTypes(specification)
                .build();
    }

    private record Fixture(
            AwsAccountRepository accountRepository,
            AwsAccountRegionRepository accountRegionRepository,
            AwsResourceRepository resourceRepository,
            AwsEc2ClientFactory clientFactory,
            Ec2Client ec2Client,
            AwsResourceSyncService syncService
    ) {
    }
}
