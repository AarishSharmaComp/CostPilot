package com.costpilot.recommendation.dto;

import com.costpilot.recommendation.entity.RecommendationEvidence;

import java.time.LocalDateTime;
import java.util.UUID;

public class RecommendationEvidenceResponse {

    private UUID id;
    private String evidenceType;
    private String metricName;
    private Double metricValue;
    private String metricUnit;
    private LocalDateTime observationStart;
    private LocalDateTime observationEnd;
    private String description;
    private String metadata;
    private LocalDateTime createdAt;

    public RecommendationEvidenceResponse(RecommendationEvidence evidence) {
        this.id = evidence.getId();
        this.evidenceType = evidence.getEvidenceType();
        this.metricName = evidence.getMetricName();
        this.metricValue = evidence.getMetricValue();
        this.metricUnit = evidence.getMetricUnit();
        this.observationStart = evidence.getObservationStart();
        this.observationEnd = evidence.getObservationEnd();
        this.description = evidence.getDescription();
        this.metadata = evidence.getMetadata();
        this.createdAt = evidence.getCreatedAt();
    }

    public UUID getId() { return id; }
    public String getEvidenceType() { return evidenceType; }
    public String getMetricName() { return metricName; }
    public Double getMetricValue() { return metricValue; }
    public String getMetricUnit() { return metricUnit; }
    public LocalDateTime getObservationStart() { return observationStart; }
    public LocalDateTime getObservationEnd() { return observationEnd; }
    public String getDescription() { return description; }
    public String getMetadata() { return metadata; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}