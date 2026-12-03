package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.AssumeRoleResponse;
import software.amazon.awssdk.services.sts.model.Credentials;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;
import software.amazon.awssdk.services.sts.model.StsException;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AwsEc2ClientFactoryTest {

    private final StsClient stsClient = mock(StsClient.class);
    private final ProfileCredentialsProvider sourceCredentialsProvider =
            mock(ProfileCredentialsProvider.class);
    private final AwsEc2ClientFactory factory = new AwsEc2ClientFactory(
            stsClient,
            sourceCredentialsProvider
    );

    @AfterEach
    void closeCredentialProviders() {
        factory.closeCredentialProviders();
    }

    @Test
    void accountsUseTheirOwnRoleAndAllClientsUseThatAccountProvider() {
        AwsAccount accountA = account(
                "111122223333",
                "arn:aws:iam::111122223333:role/CostPilotReadRole"
        );
        AwsAccount accountB = account(
                "444455556666",
                "arn:aws:iam::444455556666:role/CostPilotReadRole"
        );
        when(stsClient.getCallerIdentity()).thenReturn(sourceIdentity(
                "999900001111",
                "arn:aws:iam::999900001111:user/costpilot-source"
        ));
        AtomicInteger responseNumber = new AtomicInteger();
        when(stsClient.assumeRole(any(AssumeRoleRequest.class)))
                .thenAnswer(invocation -> assumedCredentials(responseNumber.incrementAndGet()));

        AwsCredentialsProvider providerA = factory.credentialsProvider(accountA);
        AwsCredentialsProvider providerB = factory.credentialsProvider(accountB);

        assertNotSame(providerA, providerB);
        assertEquals("ASIA0000000000000001", providerA.resolveCredentials().accessKeyId());
        assertEquals("ASIA0000000000000002", providerB.resolveCredentials().accessKeyId());

        try (Ec2Client ec2A = factory.createClient(accountA, Region.US_EAST_1.id());
             CloudWatchClient cloudWatchA = factory.createCloudWatchClient(
                     accountA, Region.US_EAST_1.id());
             CloudTrailClient cloudTrailA = factory.createCloudTrailClient(
                     accountA, Region.US_EAST_1.id());
             CostExplorerClient costExplorerA = factory.createCostExplorerClient(accountA);
             Ec2Client ec2B = factory.createClient(accountB, Region.US_EAST_1.id());
             CloudWatchClient cloudWatchB = factory.createCloudWatchClient(
                     accountB, Region.US_EAST_1.id());
             CloudTrailClient cloudTrailB = factory.createCloudTrailClient(
                     accountB, Region.US_EAST_1.id());
             CostExplorerClient costExplorerB = factory.createCostExplorerClient(accountB)) {

            assertClientCredentialsProvider(providerA,
                    ec2A.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerA,
                    cloudWatchA.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerA,
                    cloudTrailA.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerA,
                    costExplorerA.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerB,
                    ec2B.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerB,
                    cloudWatchB.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerB,
                    cloudTrailB.serviceClientConfiguration().credentialsProvider());
            assertClientCredentialsProvider(providerB,
                    costExplorerB.serviceClientConfiguration().credentialsProvider());
        }

        var requestCaptor = org.mockito.ArgumentCaptor.forClass(AssumeRoleRequest.class);
        verify(stsClient, times(2)).assumeRole(requestCaptor.capture());
        assertEquals(
                accountA.getRoleArn(),
                requestCaptor.getAllValues().get(0).roleArn()
        );
        assertEquals(
                accountB.getRoleArn(),
                requestCaptor.getAllValues().get(1).roleArn()
        );
        verify(stsClient).getCallerIdentity();
    }

    @Test
    void alreadyAssumedTargetRoleReusesSourceCredentialsWithoutSelfAssuming() {
        AwsAccount account = account(
                "111122223333",
                "arn:aws:iam::111122223333:role/CostPilotReadRole"
        );
        when(stsClient.getCallerIdentity()).thenReturn(sourceIdentity(
                "111122223333",
                "arn:aws:sts::111122223333:assumed-role/CostPilotReadRole/source-profile-session"
        ));

        AwsCredentialsProvider provider = factory.credentialsProvider(account);

        assertSame(sourceCredentialsProvider, provider);
        try (CostExplorerClient costExplorerClient =
                     factory.createCostExplorerClient(account)) {
            assertClientCredentialsProvider(
                    sourceCredentialsProvider,
                    costExplorerClient.serviceClientConfiguration().credentialsProvider()
            );
        }
        verify(stsClient).getCallerIdentity();
        verify(stsClient, never()).assumeRole(any(AssumeRoleRequest.class));
    }

    @Test
    void sameAccountButDifferentSourceRoleStillAssumesConfiguredTargetRole() {
        AwsAccount account = account(
                "111122223333",
                "arn:aws:iam::111122223333:role/CostPilotReadRole"
        );
        when(stsClient.getCallerIdentity()).thenReturn(sourceIdentity(
                "111122223333",
                "arn:aws:sts::111122223333:assumed-role/CostPilotDeveloper/source-profile-session"
        ));
        when(stsClient.assumeRole(any(AssumeRoleRequest.class)))
                .thenReturn(assumedCredentials(1));

        AwsCredentialsProvider provider = factory.credentialsProvider(account);

        assertNotSame(sourceCredentialsProvider, provider);
        verify(stsClient).assumeRole(any(AssumeRoleRequest.class));
    }

    @Test
    void missingRoleArnFailsBeforeCallingSts() {
        AwsAccount account = account("111122223333", null);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> factory.createClient(account, Region.US_EAST_1.id())
        );

        assertTrue(error.getMessage().contains("role ARN is required"));
        verify(stsClient, never()).assumeRole(any(AssumeRoleRequest.class));
    }

    @Test
    void malformedOrMismatchedRoleArnFailsBeforeCallingSts() {
        AwsAccount malformed = account("111122223333", "not-an-arn");
        AwsAccount mismatched = account(
                "111122223333",
                "arn:aws:iam::444455556666:role/CostPilotReadRole"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> factory.createClient(malformed, Region.US_EAST_1.id())
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> factory.createClient(mismatched, Region.US_EAST_1.id())
        );
        verify(stsClient, never()).getCallerIdentity();
        verify(stsClient, never()).assumeRole(any(AssumeRoleRequest.class));
    }

    @Test
    void sourceIdentityFailureDoesNotFallBackToUnverifiedSourceCredentials() {
        AwsAccount account = account(
                "111122223333",
                "arn:aws:iam::111122223333:role/CostPilotReadRole"
        );
        when(stsClient.getCallerIdentity())
                .thenThrow(new IllegalStateException("source identity unavailable"));

        assertThrows(
                IllegalStateException.class,
                () -> factory.credentialsProvider(account)
        );
        verify(stsClient, never()).assumeRole(any(AssumeRoleRequest.class));
    }

    @Test
    void assumeRoleAccessDeniedFailsWithoutReturningAClientOrFallingBack() {
        AwsAccount account = account(
                "111122223333",
                "arn:aws:iam::111122223333:role/CostPilotReadRole"
        );
        when(stsClient.getCallerIdentity()).thenReturn(sourceIdentity(
                "999900001111",
                "arn:aws:iam::999900001111:user/costpilot-source"
        ));
        when(stsClient.assumeRole(any(AssumeRoleRequest.class)))
                .thenThrow(StsException.builder()
                        .message("AccessDenied")
                        .statusCode(403)
                        .build());

        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> factory.createClient(account, Region.US_EAST_1.id())
        );

        assertTrue(error.getMessage().contains("111122223333"));
        verify(stsClient).assumeRole(any(AssumeRoleRequest.class));
    }

    private AwsAccount account(String accountId, String roleArn) {
        AwsAccount account = new AwsAccount();
        account.setId(UUID.randomUUID());
        account.setAccountId(accountId);
        account.setRoleArn(roleArn);
        return account;
    }

    private void assertClientCredentialsProvider(
            AwsCredentialsProvider sharedProvider,
            Object clientProvider
    ) {
        assertNotSame(sharedProvider, clientProvider);
        assertFalse(clientProvider instanceof AutoCloseable);
    }

    private AssumeRoleResponse assumedCredentials(int responseNumber) {
        String suffix = String.format("%016d", responseNumber);
        return AssumeRoleResponse.builder()
                .credentials(Credentials.builder()
                        .accessKeyId("ASIA" + suffix)
                        .secretAccessKey("test-secret-" + suffix)
                        .sessionToken("test-session-" + suffix)
                        .expiration(Instant.now().plusSeconds(3600))
                        .build())
                .build();
    }

    private GetCallerIdentityResponse sourceIdentity(String accountId, String arn) {
        return GetCallerIdentityResponse.builder()
                .account(accountId)
                .arn(arn)
                .userId("source-user-id")
                .build();
    }
}
