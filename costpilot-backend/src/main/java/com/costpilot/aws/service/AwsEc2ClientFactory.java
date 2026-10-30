package com.costpilot.aws.service;

import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;

@Component
public class AwsEc2ClientFactory {

    private final ProfileCredentialsProvider credentialsProvider;

    public AwsEc2ClientFactory(
            ProfileCredentialsProvider credentialsProvider
    ) {
        this.credentialsProvider = credentialsProvider;
    }

    public Ec2Client createClient(String regionCode) {

        return Ec2Client.builder()
                .region(Region.of(regionCode))
                .credentialsProvider(credentialsProvider)
                .build();
    }
    public CloudTrailClient createCloudTrailClient(String regionCode) {
    return CloudTrailClient.builder()
            .region(Region.of(regionCode))
            .credentialsProvider(credentialsProvider)
            .build();
}
public CloudWatchClient createCloudWatchClient(String regionCode) {

    return CloudWatchClient.builder()
            .region(Region.of(regionCode))
            .credentialsProvider(credentialsProvider)
            .build();
}
}