package com.costpilot.recommendation.repository;

import com.costpilot.recommendation.entity.RecommendationResizeAction;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface RecommendationResizeActionRepository
        extends JpaRepository<RecommendationResizeAction, UUID> {

    Optional<RecommendationResizeAction> findByRecommendation_Id(UUID recommendationId);

    @EntityGraph(attributePaths = {"awsAccount", "resource", "resource.region"})
    Optional<RecommendationResizeAction> findWithAccountById(UUID id);

    Optional<RecommendationResizeAction> findFirstByStatusOrderByCreatedAtAsc(String status);

    @EntityGraph(attributePaths = {"awsAccount", "resource", "resource.region"})
    Optional<RecommendationResizeAction> findFirstByResource_IdAndActionTypeOrderByCreatedAtDesc(
            UUID resourceId,
            String actionType
    );

    boolean existsByResource_IdAndStatusIn(UUID resourceId, List<String> statuses);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update RecommendationResizeAction a set a.status = :nextStatus, "
            + "a.updatedAt = :updatedAt where a.id = :id and a.status = :expectedStatus")
    int claim(
            @Param("id") UUID id,
            @Param("expectedStatus") String expectedStatus,
            @Param("nextStatus") String nextStatus,
            @Param("updatedAt") LocalDateTime updatedAt
    );
}
