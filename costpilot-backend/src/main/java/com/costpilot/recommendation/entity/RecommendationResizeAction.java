package com.costpilot.recommendation.entity;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsResource;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "ec2_resize_actions",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_ec2_resize_action_recommendation",
                columnNames = "recommendation_id"
        ),
        indexes = @Index(name = "ix_ec2_resize_action_status_created", columnList = "status, created_at")
)
public class RecommendationResizeAction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "action_type", nullable = false, length = 32,
            columnDefinition = "varchar(32) not null default 'RECOMMENDATION'")
    private String actionType = "RECOMMENDATION";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recommendation_id")
    private Recommendation recommendation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "aws_account_id", nullable = false)
    private AwsAccount awsAccount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resource_id")
    private AwsResource resource;

    @Column(name = "instance_id")
    private String instanceId;

    @Column(name = "region_code")
    private String regionCode;

    @Column(name = "current_instance_type")
    private String currentInstanceType;

    @Column(name = "target_instance_type")
    private String targetInstanceType;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(columnDefinition = "text")
    private String message;

    @Column(name = "decided_by", nullable = false)
    private String decidedBy;

    @Column(name = "decision_note", columnDefinition = "text")
    private String decisionNote;

    @Column(name = "impact_confirmed", nullable = false)
    private boolean impactConfirmed;

    @Column(name = "decision_at", nullable = false)
    private LocalDateTime decisionAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UUID getId() { return id; }
    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }
    public Recommendation getRecommendation() { return recommendation; }
    public void setRecommendation(Recommendation recommendation) { this.recommendation = recommendation; }
    public AwsAccount getAwsAccount() { return awsAccount; }
    public void setAwsAccount(AwsAccount awsAccount) { this.awsAccount = awsAccount; }
    public AwsResource getResource() { return resource; }
    public void setResource(AwsResource resource) { this.resource = resource; }
    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }
    public String getRegionCode() { return regionCode; }
    public void setRegionCode(String regionCode) { this.regionCode = regionCode; }
    public String getCurrentInstanceType() { return currentInstanceType; }
    public void setCurrentInstanceType(String currentInstanceType) { this.currentInstanceType = currentInstanceType; }
    public String getTargetInstanceType() { return targetInstanceType; }
    public void setTargetInstanceType(String targetInstanceType) { this.targetInstanceType = targetInstanceType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }
    public String getDecisionNote() { return decisionNote; }
    public void setDecisionNote(String decisionNote) { this.decisionNote = decisionNote; }
    public boolean isImpactConfirmed() { return impactConfirmed; }
    public void setImpactConfirmed(boolean impactConfirmed) { this.impactConfirmed = impactConfirmed; }
    public LocalDateTime getDecisionAt() { return decisionAt; }
    public void setDecisionAt(LocalDateTime decisionAt) { this.decisionAt = decisionAt; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
