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
import software.amazon.awssdk.services.ec2.model.Placement;
import software.amazon.awssdk.services.ec2.model.ProcessorInfo;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.VCpuInfo;
import software.amazon.awssdk.services.ec2.paginators.DescribeInstancesIterable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        assertTrue(metadata.has("ec2Specifications"));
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
        Instance instance = Instance.builder()
                .instanceId(INSTANCE_ID)
                .instanceType(InstanceType.T3_LARGE)
                .state(InstanceState.builder().name(InstanceStateName.RUNNING).build())
                .placement(Placement.builder().availabilityZone(REGION + "a").build())
                .launchTime(Instant.parse("2025-01-01T00:00:00Z"))
                .tags(Tag.builder().key("Name").value("worker").build())
                .build();
        DescribeInstancesResponse page = DescribeInstancesResponse.builder()
                .reservations(Reservation.builder().instances(instance).build())
                .build();
        DescribeInstancesIterable paginator = mock(DescribeInstancesIterable.class);
        when(ec2Client.describeInstancesPaginator(any(DescribeInstancesRequest.class)))
                .thenReturn(paginator);
        when(paginator.iterator()).thenReturn(List.of(page).iterator());
    }

    private DescribeInstanceTypesResponse specificationsResponse() {
        InstanceTypeInfo specification = InstanceTypeInfo.builder()
                .instanceType(InstanceType.T3_LARGE)
                .vCpuInfo(VCpuInfo.builder().defaultVCpus(2).build())
                .memoryInfo(MemoryInfo.builder().sizeInMiB(8192L).build())
                .processorInfo(ProcessorInfo.builder()
                        .supportedArchitectures(
                                ArchitectureType.X86_64,
                                ArchitectureType.ARM64
                        )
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
