package com.costpilot.aws.repository;

import com.costpilot.aws.entity.ResourceMetric;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ResourceMetricRepository extends JpaRepository<ResourceMetric, Long> {

    List<ResourceMetric> findByResource_Id(UUID resourceId);

    List<ResourceMetric> findByResource_IdAndMetricName(
            UUID resourceId,
            String metricName
    );

    List<ResourceMetric> findByResource_IdAndMetricNameAndTimestampBetween(
            UUID resourceId,
            String metricName,
            LocalDateTime startTime,
            LocalDateTime endTime
    );

    List<ResourceMetric> findByResource_IdAndTimestampBetween(
            UUID resourceId,
            LocalDateTime startTime,
            LocalDateTime endTime
    );

    Optional<ResourceMetric> findFirstByResource_IdAndMetricNameAndTimestampAndStatisticOrderByIdAsc(
            UUID resourceId,
            String metricName,
            LocalDateTime timestamp,
            String statistic
    );
}
