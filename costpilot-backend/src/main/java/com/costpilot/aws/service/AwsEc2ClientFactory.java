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
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AwsEc2ClientFactory {

    private static final Pattern IAM_ROLE_ARN = Pattern.compile(
            "^arn:[a-z0-9-]+:iam::(\\d{12}):role/.+$"
    );

    private final StsClient stsClient;
    private final ConcurrentMap<ProviderKey, StsAssumeRoleCredentialsProvider>
            credentialsProviders = new ConcurrentHashMap<>();

    public AwsEc2ClientFactory(
            StsClient stsClient
    ) {
        this.stsClient = stsClient;
    }

    public Ec2Client createClient(AwsAccount account, String regionCode) {

        return Ec2Client.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(credentialsProvider(account))
                .build();
    }

    public CloudTrailClient createCloudTrailClient(
            AwsAccount account,
            String regionCode
    ) {
        return CloudTrailClient.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(credentialsProvider(account))
                .build();
    }

    public CloudWatchClient createCloudWatchClient(
            AwsAccount account,
            String regionCode
    ) {
        return CloudWatchClient.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(credentialsProvider(account))
                .build();
    }

    public CostExplorerClient createCostExplorerClient(AwsAccount account) {
        return CostExplorerClient.builder()
                .region(Region.US_EAST_1)
                .credentialsProvider(credentialsProvider(account))
                .build();
    }

    AwsCredentialsProvider credentialsProvider(AwsAccount account) {
        String roleArn = validateRoleArn(account);
        String accountKey = account.getId() != null
                ? account.getId().toString()
                : account.getAccountId();
        ProviderKey key = new ProviderKey(accountKey, roleArn);

        return credentialsProviders.computeIfAbsent(key, ignored -> {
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
        });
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

        if (!matcher.group(1).equals(accountId)) {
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
        credentialsProviders.values().forEach(StsAssumeRoleCredentialsProvider::close);
        credentialsProviders.clear();
    }

    private record ProviderKey(String accountKey, String roleArn) {
    }
}
