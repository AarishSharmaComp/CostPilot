package com.costpilot.aws.service;

import jakarta.annotation.PreDestroy;
import com.costpilot.aws.entity.AwsAccount;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.pricing.PricingClient;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AwsEc2ClientFactory {

    private static final Pattern IAM_ROLE_ARN = Pattern.compile(
            "^arn:([a-z0-9-]+):iam::(\\d{12}):role/(.+)$"
    );
    private static final Pattern ASSUMED_ROLE_ARN = Pattern.compile(
            "^arn:([a-z0-9-]+):sts::(\\d{12}):assumed-role/(.+)$"
    );

    private final StsClient stsClient;
    private final AwsCredentialsProvider sourceCredentialsProvider;
    private final ConcurrentMap<ProviderKey, AwsCredentialsProvider>
            credentialsProviders = new ConcurrentHashMap<>();
    private volatile SourceIdentity cachedSourceIdentity;

    public AwsEc2ClientFactory(
            StsClient stsClient,
            AwsCredentialsProvider sourceCredentialsProvider
    ) {
        this.stsClient = stsClient;
        this.sourceCredentialsProvider = sourceCredentialsProvider;
    }

    public Ec2Client createClient(AwsAccount account, String regionCode) {

        return Ec2Client.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(clientCredentialsProvider(account))
                .build();
    }

    public CloudTrailClient createCloudTrailClient(
            AwsAccount account,
            String regionCode
    ) {
        return CloudTrailClient.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(clientCredentialsProvider(account))
                .build();
    }

    public CloudWatchClient createCloudWatchClient(
            AwsAccount account,
            String regionCode
    ) {
        return CloudWatchClient.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(clientCredentialsProvider(account))
                .build();
    }

    public CostExplorerClient createCostExplorerClient(AwsAccount account) {
        return CostExplorerClient.builder()
                .region(Region.US_EAST_1)
                .credentialsProvider(clientCredentialsProvider(account))
                .build();
    }

    public PricingClient createPricingClient() {
        return PricingClient.builder()
                .region(Region.US_EAST_1)
                .credentialsProvider(nonClosingCredentialsProvider(sourceCredentialsProvider))
                .build();
    }

    private AwsCredentialsProvider clientCredentialsProvider(AwsAccount account) {
        return nonClosingCredentialsProvider(credentialsProvider(account));
    }

    /**
     * Service clients are created for individual sync operations and closed afterwards.
     * Do not let those clients close credential providers that this factory shares across
     * requests; profile providers can own the STS client needed to refresh source credentials.
     */
    private static AwsCredentialsProvider nonClosingCredentialsProvider(
            AwsCredentialsProvider delegate
    ) {
        return delegate::resolveCredentials;
    }

    AwsCredentialsProvider credentialsProvider(AwsAccount account) {
        String roleArn = validateRoleArn(account);
        String accountKey = account.getId() != null
                ? account.getId().toString()
                : account.getAccountId();
        ProviderKey key = new ProviderKey(accountKey, roleArn);

        return credentialsProviders.computeIfAbsent(
                key,
                ignored -> createCredentialsProvider(account, roleArn)
        );
    }

    private AwsCredentialsProvider createCredentialsProvider(
            AwsAccount account,
            String roleArn
    ) {
        if (sourceIdentityMatchesRole(sourceIdentity(), roleArn)) {
            return sourceCredentialsProvider;
        }

        StsAssumeRoleCredentialsProvider provider =
                StsAssumeRoleCredentialsProvider.builder()
                        .stsClient(stsClient)
                        .refreshRequest(AssumeRoleRequest.builder()
                                .roleArn(roleArn)
                                .roleSessionName(sessionName(account))
                                .build())
                        .build();

        try {
            // Fail before the service operation if the role cannot be assumed.
            provider.resolveCredentials();
        } catch (RuntimeException exception) {
            provider.close();
            throw new IllegalStateException(
                    "Unable to assume the configured AWS role for account "
                            + account.getAccountId(),
                    exception
            );
        }

        return provider;
    }

    private SourceIdentity sourceIdentity() {
        SourceIdentity identity = cachedSourceIdentity;
        if (identity != null) {
            return identity;
        }

        synchronized (this) {
            identity = cachedSourceIdentity;
            if (identity == null) {
                try {
                    GetCallerIdentityResponse response = stsClient.getCallerIdentity();
                    if (response.account() == null || response.account().isBlank()
                            || response.arn() == null || response.arn().isBlank()) {
                        throw new IllegalStateException(
                                "AWS STS returned an incomplete source identity"
                        );
                    }
                    identity = SourceIdentity.from(response);
                    cachedSourceIdentity = identity;
                } catch (RuntimeException exception) {
                    throw new IllegalStateException(
                            "Unable to determine the configured AWS source identity",
                            exception
                    );
                }
            }
        }

        return identity;
    }

    private boolean sourceIdentityMatchesRole(
            SourceIdentity sourceIdentity,
            String targetRoleArn
    ) {
        Matcher targetRole = IAM_ROLE_ARN.matcher(targetRoleArn);
        Matcher sourceRole = ASSUMED_ROLE_ARN.matcher(sourceIdentity.arn());
        if (!targetRole.matches() || !sourceRole.matches()) {
            return false;
        }

        String targetRolePath = targetRole.group(3);
        String sourceRoleAndSession = sourceRole.group(3);
        int sessionSeparator = sourceRoleAndSession.lastIndexOf('/');
        if (sessionSeparator <= 0) {
            return false;
        }

        String sourceRolePath = sourceRoleAndSession.substring(0, sessionSeparator);
        return targetRole.group(1).equals(sourceRole.group(1))
                && targetRole.group(2).equals(sourceIdentity.accountId())
                && targetRole.group(2).equals(sourceRole.group(2))
                && targetRolePath.equals(sourceRolePath);
    }

    private String validateRoleArn(AwsAccount account) {
        if (account == null) {
            throw new IllegalArgumentException("AWS account is required");
        }

        String accountId = account.getAccountId();
        String roleArn = account.getRoleArn();

        if (roleArn == null || roleArn.isBlank()) {
            throw new IllegalArgumentException(
                    "A role ARN is required for AWS account " + accountId
            );
        }

        Matcher matcher = IAM_ROLE_ARN.matcher(roleArn.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "The configured role ARN is invalid for AWS account " + accountId
            );
        }

        if (!matcher.group(2).equals(accountId)) {
            throw new IllegalArgumentException(
                    "The configured role ARN account does not match AWS account "
                            + accountId
            );
        }

        return roleArn.trim();
    }

    private String sessionName(AwsAccount account) {
        String accountKey = account.getId() == null
                ? account.getAccountId()
                : account.getId().toString().replace("-", "");
        return "costpilot-" + accountKey;
    }

    @PreDestroy
    public void closeCredentialProviders() {
        credentialsProviders.values().forEach(provider -> {
            if (provider instanceof StsAssumeRoleCredentialsProvider assumedRoleProvider) {
                assumedRoleProvider.close();
            }
        });
        credentialsProviders.clear();
    }

    private record SourceIdentity(String accountId, String arn) {
        private static SourceIdentity from(GetCallerIdentityResponse response) {
            return new SourceIdentity(response.account(), response.arn());
        }
    }

    private record ProviderKey(String accountKey, String roleArn) {
    }
}
