package com.costpilot.aws.repository;

import com.costpilot.aws.entity.AwsAccountRegion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AwsAccountRegionRepository
        extends JpaRepository<AwsAccountRegion, UUID> {

    List<AwsAccountRegion> findByAwsAccount_IdOrderByAwsRegion_Code(UUID accountId);

    List<AwsAccountRegion> findByAwsAccount_IdAndEnabledTrueOrderByAwsRegion_Code(
            UUID accountId
    );

    Optional<AwsAccountRegion> findByAwsAccount_IdAndAwsRegion_Code(
            UUID accountId,
            String regionCode
    );

    Optional<AwsAccountRegion> findByAwsAccount_IdAndAwsRegion_Id(
            UUID accountId,
            Integer regionId
    );
}
