package com.costpilot.aws.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.Placement;

import java.util.Optional;

/**
 * Versioned snapshot of the EC2 configuration returned by DescribeInstances.
 * Nullable fields stay null when AWS does not return them.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Ec2InstanceSnapshot(
        int schemaVersion,
        String architecture,
        String amiId,
        String platform,
        String platformDetails,
        String tenancy,
        String virtualizationType,
        String availabilityZone,
        String instanceType,
        String region
) {

    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final String METADATA_KEY = "ec2InstanceSnapshot";

    public static Ec2InstanceSnapshot from(Instance instance, String regionCode) {
        Placement placement = instance.placement();

        return new Ec2InstanceSnapshot(
                CURRENT_SCHEMA_VERSION,
                instance.architectureAsString(),
                instance.imageId(),
                instance.platformAsString(),
                instance.platformDetails(),
                placement == null ? null : placement.tenancyAsString(),
                instance.virtualizationTypeAsString(),
                placement == null ? null : placement.availabilityZone(),
                instance.instanceTypeAsString(),
                regionCode
        );
    }

    /**
     * Reads only snapshots using the supported contract version. A missing,
     * malformed-shape, or newer-version section is treated as unavailable.
     * Malformed JSON remains an error so callers do not silently discard data.
     */
    public static Optional<Ec2InstanceSnapshot> readFromMetadata(
            String metadataJson,
            ObjectMapper objectMapper
    ) throws JsonProcessingException {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Optional.empty();
        }

        JsonNode root = objectMapper.readTree(metadataJson);
        if (root == null || !root.isObject()) {
            return Optional.empty();
        }

        JsonNode snapshotNode = root.path(METADATA_KEY);
        if (!snapshotNode.isObject()
                || snapshotNode.path("schemaVersion").asInt(-1)
                != CURRENT_SCHEMA_VERSION) {
            return Optional.empty();
        }

        return Optional.of(objectMapper.treeToValue(
                snapshotNode,
                Ec2InstanceSnapshot.class
        ));
    }

    /**
     * True only when the identity and compatibility fields needed for a safe
     * type comparison are available. Platform is nullable for some AWS images;
     * platformDetails is the broader compatibility/pricing descriptor.
     */
    public boolean isCompatibilityReady() {
        return hasText(architecture)
                && hasText(amiId)
                && hasText(platformDetails)
                && hasText(tenancy)
                && hasText(virtualizationType)
                && hasText(availabilityZone)
                && hasText(instanceType)
                && hasText(region);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
