package com.costpilot.aws.repository;

import com.costpilot.aws.entity.AwsResource;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AwsResourceRepository extends JpaRepository<AwsResource, UUID> {

    List<AwsResource> findByAwsAccount_Id(UUID awsAccountId);

    @EntityGraph(attributePaths = {"region"})
    List<AwsResource> findWithRegionByAwsAccount_Id(UUID awsAccountId);

    long countByAwsAccount_Id(UUID awsAccountId);

    Optional<AwsResource> findByAwsAccount_IdAndResourceId(
            UUID awsAccountId,
            String resourceId
    );

    @EntityGraph(attributePaths = {"awsAccount", "region"})
    Optional<AwsResource> findWithAccountAndRegionById(UUID id);

    boolean existsByAwsAccount_IdAndResourceId(
            UUID awsAccountId,
            String resourceId
    );
    @Query("""
    SELECT COUNT(r)
    FROM AwsResource r
    WHERE LOWER(r.serviceName) = 'ec2'
      AND LOWER(r.status) IN ('running', 'stopped')
""")
long countActiveEc2Resources();
List<AwsResource> findByAwsAccount_IdAndServiceNameIgnoreCase(
        UUID awsAccountId,
        String serviceName
);
}
