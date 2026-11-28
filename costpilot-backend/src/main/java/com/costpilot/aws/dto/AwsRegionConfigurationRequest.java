package com.costpilot.aws.dto;

import jakarta.validation.constraints.NotNull;

public record AwsRegionConfigurationRequest(@NotNull Boolean enabled) {
}
