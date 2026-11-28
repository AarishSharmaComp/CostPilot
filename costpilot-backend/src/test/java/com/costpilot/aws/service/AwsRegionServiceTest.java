package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsAccountRegion;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.repository.AwsAccountRegionRepository;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsRegionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsResponse;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.Region;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AwsRegionServiceTest {

    private AwsAccountRepository accountRepository;
    private AwsEc2ClientFactory clientFactory;
    private AwsRegionRepository regionRepository;
    private AwsAccountRegionRepository accountRegionRepository;
    private AwsRegionService service;
    private AwsAccount accountA;
    private AwsAccount accountB;
    private AwsRegion sharedRegion;
    private Ec2Client ec2Client;
    private final Map<String, AwsRegion> catalog = new HashMap<>();
    private final List<AwsAccountRegion> savedMappings = new ArrayList<>();
    private final AtomicInteger nextRegionId = new AtomicInteger(10);

    @BeforeEach
    void setUp() {
        accountRepository = mock(AwsAccountRepository.class);
        clientFactory = mock(AwsEc2ClientFactory.class);
        regionRepository = mock(AwsRegionRepository.class);
        accountRegionRepository = mock(AwsAccountRegionRepository.class);
        service = new AwsRegionService(
                accountRepository,
                clientFactory,
                regionRepository,
                accountRegionRepository
        );

        accountA = account(UUID.randomUUID(), "111111111111", "us-east-1");
        accountB = account(UUID.randomUUID(), "222222222222", "eu-west-1");
        when(accountRepository.findById(accountA.getId())).thenReturn(Optional.of(accountA));
        when(accountRepository.findById(accountB.getId())).thenReturn(Optional.of(accountB));
        when(accountRegionRepository.findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId()))
                .thenReturn(List.of());
        when(accountRegionRepository.findByAwsAccount_IdOrderByAwsRegion_Code(accountB.getId()))
                .thenReturn(List.of());

        sharedRegion = region(9, "us-east-1", true);
        catalog.put(sharedRegion.getCode(), sharedRegion);
        when(regionRepository.findByCode(anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(catalog.get(invocation.getArgument(0))));
        when(regionRepository.save(any(AwsRegion.class))).thenAnswer(invocation -> {
            AwsRegion region = invocation.getArgument(0);
            if (region.getId() == null) {
                region.setId(nextRegionId.getAndIncrement());
            }
            catalog.put(region.getCode(), region);
            return region;
        });

        ec2Client = mock(Ec2Client.class);
        when(clientFactory.createClient(any(AwsAccount.class), anyString()))
                .thenReturn(ec2Client);
        when(accountRegionRepository.save(any(AwsAccountRegion.class))).thenAnswer(invocation -> {
            AwsAccountRegion configuration = invocation.getArgument(0);
            savedMappings.add(configuration);
            return configuration;
        });
    }

    @Test
    void firstDiscoveryEnablesOnlyConfiguredDefaultRegion() {
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(discoveryResponse("us-east-1", "us-west-2", "eu-central-1"));

        assertEquals(3, service.syncRegions(accountA.getId()));

        List<AwsAccountRegion> saved = savedConfigurations();
        assertEquals(3, saved.size());
        assertTrue(saved.stream().filter(value -> code(value).equals("us-east-1"))
                .findFirst().orElseThrow().isEnabled());
        assertFalse(saved.stream().filter(value -> code(value).equals("us-west-2"))
                .findFirst().orElseThrow().isEnabled());
        assertFalse(saved.stream().filter(value -> code(value).equals("eu-central-1"))
                .findFirst().orElseThrow().isEnabled());
        assertTrue(saved.stream().allMatch(value -> value.getAwsAccount() == accountA));
        verify(clientFactory).createClient(accountA, "us-east-1");
        verify(accountRegionRepository).findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId());
        verify(accountRegionRepository, never())
                .findByAwsAccount_IdOrderByAwsRegion_Code(accountB.getId());
    }

    @Test
    void firstDiscoveryWithMissingDefaultEnablesNoArbitraryRegion() {
        accountA.setDefaultRegion(null);
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(discoveryResponse("us-east-1", "us-west-2"));

        service.syncRegions(accountA.getId());

        assertEquals(2, savedConfigurations().size());
        assertTrue(savedConfigurations().stream().noneMatch(AwsAccountRegion::isEnabled));
        verify(clientFactory).createClient(accountA, "ap-south-1");
    }

    @Test
    void configuredDefaultNotReturnedDoesNotEnableAnArbitraryRegion() {
        accountA.setDefaultRegion("ap-southeast-2");
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(discoveryResponse("us-east-1", "us-west-2"));

        service.syncRegions(accountA.getId());

        assertTrue(savedConfigurations().stream().noneMatch(AwsAccountRegion::isEnabled));
    }

    @Test
    void rediscoveryPreservesEnabledAndDisabledChoicesAndDisablesOmittedRegions() {
        AwsRegion disabledRegion = region(11, "us-west-2", false);
        AwsRegion omittedRegion = region(12, "eu-west-1", false);
        AwsAccountRegion enabledForA = configuration(accountA, sharedRegion, true);
        AwsAccountRegion disabledForA = configuration(accountA, disabledRegion, false);
        AwsAccountRegion omittedForA = configuration(accountA, omittedRegion, true);
        when(accountRegionRepository.findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId()))
                .thenReturn(List.of(enabledForA, disabledForA, omittedForA));
        catalog.put(disabledRegion.getCode(), disabledRegion);
        catalog.put(omittedRegion.getCode(), omittedRegion);
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(discoveryResponse("us-east-1", "us-west-2"));

        service.syncRegions(accountA.getId());

        assertTrue(enabledForA.isEnabled());
        assertFalse(disabledForA.isEnabled());
        assertFalse(omittedForA.isEnabled());
        assertEquals(1, savedConfigurations().size());
        assertSame(omittedForA, savedConfigurations().get(0));
        assertTrue(catalog.containsKey("eu-west-1"));
    }

    @Test
    void omittedRegionReturningLaterRetainsItsDisabledPreference() {
        AwsRegion previouslyOmitted = region(13, "us-west-2", false);
        AwsAccountRegion disabledForA = configuration(accountA, previouslyOmitted, false);
        when(accountRegionRepository.findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId()))
                .thenReturn(List.of(disabledForA));
        catalog.put(previouslyOmitted.getCode(), previouslyOmitted);
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(discoveryResponse("us-west-2"));

        service.syncRegions(accountA.getId());

        assertFalse(disabledForA.isEnabled());
        assertTrue(savedConfigurations().isEmpty());
        assertSame(disabledForA, accountRegionRepository
                .findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId()).get(0));
    }

    @Test
    void discoveryFailureLeavesExistingSettingsUnchanged() {
        AwsAccountRegion enabledForA = configuration(accountA, sharedRegion, true);
        when(accountRegionRepository.findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId()))
                .thenReturn(List.of(enabledForA));
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenThrow((Ec2Exception) Ec2Exception.builder()
                        .message("AccessDenied")
                        .statusCode(403)
                        .build());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.syncRegions(accountA.getId())
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
        assertTrue(enabledForA.isEnabled());
        verify(accountRegionRepository, never())
                .findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId());
        verify(accountRegionRepository, never()).save(any(AwsAccountRegion.class));
        verify(regionRepository, never()).findByCode(anyString());
    }

    @Test
    void accountADiscoveryDoesNotReadOrModifyAccountBConfiguration() {
        when(ec2Client.describeRegions(any(DescribeRegionsRequest.class)))
                .thenReturn(discoveryResponse("us-east-1"));

        service.syncRegions(accountA.getId());

        assertEquals(1, savedConfigurations().size());
        assertSame(accountA, savedConfigurations().get(0).getAwsAccount());
        verify(accountRegionRepository, never())
                .findByAwsAccount_IdOrderByAwsRegion_Code(accountB.getId());
    }

    @Test
    void disablingRegionForAccountADoesNotChangeAccountB() {
        AwsAccountRegion enabledForA = configuration(accountA, sharedRegion, true);
        AwsAccountRegion enabledForB = configuration(accountB, sharedRegion, true);
        when(accountRegionRepository.findByAwsAccount_IdAndAwsRegion_Code(
                accountA.getId(), "us-east-1"
        )).thenReturn(Optional.of(enabledForA));

        service.setRegionEnabled(accountA.getId(), "us-east-1", false);

        assertFalse(enabledForA.isEnabled());
        assertTrue(enabledForB.isEnabled());
        verify(accountRegionRepository).save(enabledForA);
        verify(accountRegionRepository, never()).save(enabledForB);
    }

    @Test
    void invalidAccountReturnsNotFoundWithoutDiscoveringRegions() {
        UUID missingId = UUID.randomUUID();

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getRegions(missingId)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(clientFactory, never()).createClient(any(AwsAccount.class), anyString());
        verify(accountRegionRepository, never())
                .findByAwsAccount_IdOrderByAwsRegion_Code(missingId);
    }

    @Test
    void regionListIsLoadedOnlyForRequestedAccount() {
        AwsAccountRegion regionForA = configuration(accountA, sharedRegion, true);
        when(accountRegionRepository.findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId()))
                .thenReturn(List.of(regionForA));

        var response = service.getRegions(accountA.getId());

        assertEquals(1, response.size());
        assertEquals("us-east-1", response.get(0).code());
        assertTrue(response.get(0).enabled());
        verify(accountRegionRepository)
                .findByAwsAccount_IdOrderByAwsRegion_Code(accountA.getId());
        verify(accountRegionRepository, never())
                .findByAwsAccount_IdOrderByAwsRegion_Code(accountB.getId());
    }

    private AwsAccount account(UUID id, String awsAccountId, String defaultRegion) {
        AwsAccount account = new AwsAccount();
        account.setId(id);
        account.setAccountId(awsAccountId);
        account.setRoleArn("arn:aws:iam::" + awsAccountId + ":role/CostPilotReadRole");
        account.setDefaultRegion(defaultRegion);
        return account;
    }

    private AwsRegion region(Integer id, String code, boolean active) {
        AwsRegion region = new AwsRegion();
        region.setId(id);
        region.setCode(code);
        region.setName(code);
        region.setActive(active); // Legacy global value does not drive account settings.
        return region;
    }

    private AwsAccountRegion configuration(
            AwsAccount account,
            AwsRegion region,
            boolean enabled
    ) {
        AwsAccountRegion configuration = new AwsAccountRegion();
        configuration.setAwsAccount(account);
        configuration.setAwsRegion(region);
        configuration.setEnabled(enabled);
        return configuration;
    }

    private List<AwsAccountRegion> savedConfigurations() {
        return new ArrayList<>(savedMappings);
    }

    private String code(AwsAccountRegion configuration) {
        return configuration.getAwsRegion().getCode();
    }

    private DescribeRegionsResponse discoveryResponse(String... codes) {
        return DescribeRegionsResponse.builder()
                .regions(java.util.Arrays.stream(codes)
                        .map(code -> Region.builder().regionName(code).build())
                        .toList())
                .build();
    }
}
