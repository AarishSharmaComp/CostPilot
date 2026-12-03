package com.costpilot.aws.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.ec2.model.ArchitectureValues;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.Placement;
import software.amazon.awssdk.services.ec2.model.Tenancy;
import software.amazon.awssdk.services.ec2.model.VirtualizationType;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ec2InstanceSnapshotTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parsesCompleteSnapshotUsingTheVersionedMetadataContract() throws Exception {
        Instance instance = Instance.builder()
                .architecture(ArchitectureValues.X86_64)
                .imageId("ami-x86")
                .platformDetails("Linux/UNIX")
                .virtualizationType(VirtualizationType.HVM)
                .instanceType("m7i.large")
                .placement(Placement.builder()
                        .availabilityZone("us-east-1a")
                        .tenancy(Tenancy.DEFAULT)
                        .build())
                .build();
        Ec2InstanceSnapshot snapshot = Ec2InstanceSnapshot.from(instance, "us-east-1");
        String metadata = objectMapper.writeValueAsString(Map.of(
                Ec2InstanceSnapshot.METADATA_KEY,
                snapshot
        ));

        Optional<Ec2InstanceSnapshot> parsed =
                Ec2InstanceSnapshot.readFromMetadata(metadata, objectMapper);

        assertTrue(parsed.isPresent());
        assertEquals(snapshot, parsed.orElseThrow());
        assertTrue(parsed.orElseThrow().isCompatibilityReady());
    }

    @Test
    void keepsUnavailableAwsFieldsNullAndMarksSnapshotIncomplete() throws Exception {
        Instance instance = Instance.builder()
                .instanceType("m7i.large")
                .build();
        Ec2InstanceSnapshot snapshot = Ec2InstanceSnapshot.from(instance, "us-east-1");
        String metadata = objectMapper.writeValueAsString(Map.of(
                Ec2InstanceSnapshot.METADATA_KEY,
                snapshot
        ));

        var parsed = Ec2InstanceSnapshot.readFromMetadata(metadata, objectMapper)
                .orElseThrow();

        assertNull(parsed.architecture());
        assertNull(parsed.amiId());
        assertNull(parsed.platform());
        assertNull(parsed.platformDetails());
        assertNull(parsed.tenancy());
        assertNull(parsed.virtualizationType());
        assertNull(parsed.availabilityZone());
        assertEquals("m7i.large", parsed.instanceType());
        assertEquals("us-east-1", parsed.region());
        assertFalse(parsed.isCompatibilityReady());
    }

    @Test
    void returnsNoSnapshotForMissingOrUnsupportedMetadataVersions() throws Exception {
        assertTrue(Ec2InstanceSnapshot.readFromMetadata(null, objectMapper).isEmpty());
        assertTrue(Ec2InstanceSnapshot.readFromMetadata("{}", objectMapper).isEmpty());

        String futureVersion = objectMapper.writeValueAsString(Map.of(
                Ec2InstanceSnapshot.METADATA_KEY,
                Map.of("schemaVersion", Ec2InstanceSnapshot.CURRENT_SCHEMA_VERSION + 1)
        ));
        assertTrue(Ec2InstanceSnapshot.readFromMetadata(
                futureVersion, objectMapper
        ).isEmpty());
        assertThrows(JsonProcessingException.class, () -> Ec2InstanceSnapshot.readFromMetadata(
                "{invalid-json", objectMapper
        ));
    }

    @Test
    void retainsArchitectureTenancyAndAvailabilityZoneValuesExactly() {
        Instance armDedicated = Instance.builder()
                .architecture(ArchitectureValues.ARM64)
                .instanceType("m7g.large")
                .placement(Placement.builder()
                        .availabilityZone("ap-south-1b")
                        .tenancy(Tenancy.DEDICATED)
                        .build())
                .build();

        Ec2InstanceSnapshot snapshot = Ec2InstanceSnapshot.from(
                armDedicated,
                "ap-south-1"
        );

        assertEquals("arm64", snapshot.architecture());
        assertEquals("dedicated", snapshot.tenancy());
        assertEquals("ap-south-1b", snapshot.availabilityZone());
        assertEquals("ap-south-1", snapshot.region());
    }
}
