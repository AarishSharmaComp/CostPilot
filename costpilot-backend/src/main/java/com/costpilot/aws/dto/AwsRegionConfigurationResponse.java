package com.costpilot.aws.dto;

public record AwsRegionConfigurationResponse(
        String code,
        String name,
        boolean enabled
) {
}
