package com.costpilot.aws.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;

@Configuration
public class AwsConfig {

    @Bean
    public AwsCredentialsProvider awsCredentialsProvider(
            @Value("${costpilot.aws.source-profile:${AWS_PROFILE:costpilot}}")
            String profileName
    ) {
        if (profileName == null || profileName.isBlank()) {
            return DefaultCredentialsProvider.create();
        }
        return ProfileCredentialsProvider.builder()
                .profileName(profileName)
                .build();
    }

    @Bean
    public StsClient stsClient(
            AwsCredentialsProvider awsCredentialsProvider
    ) {
        return StsClient.builder()
                .region(Region.US_EAST_1)
                .credentialsProvider(awsCredentialsProvider)
                .build();
    }
}
