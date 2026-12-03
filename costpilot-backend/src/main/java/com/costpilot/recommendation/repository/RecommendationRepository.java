package com.costpilot.recommendation.repository;

import com.costpilot.recommendation.entity.Recommendation;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RecommendationRepository
        extends JpaRepository<Recommendation, UUID> {

    @EntityGraph(attributePaths = {"awsAccount", "resource"})
    Optional<Recommendation> findWithAccountAndResourceById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"awsAccount", "resource", "resource.awsAccount", "resource.region"})
    @Query("select r from Recommendation r where r.id = :id")
    Optional<Recommendation> findForDecision(@Param("id") UUID id);

    List<Recommendation> findByAwsAccount_Id(UUID awsAccountId);

    List<Recommendation> findByResource_Id(UUID resourceId);

    List<Recommendation> findByStatus(String status);

    List<Recommendation> findByAwsAccount_IdAndStatus(
            UUID awsAccountId,
            String status
    );
}
