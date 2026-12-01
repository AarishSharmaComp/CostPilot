package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentRecommendationReviewRequest;
import com.costpilot.agent.dto.AgentRecommendationReviewResponse;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewRequest;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewResponse;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.entity.RecommendationEvidence;
import com.costpilot.recommendation.repository.RecommendationEvidenceRepository;
import com.costpilot.recommendation.repository.RecommendationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class AgentRecommendationReviewService {

    private final RecommendationRepository recommendationRepository;
    private final RecommendationEvidenceRepository evidenceRepository;
    private final AgentServiceClient agentServiceClient;

    public AgentRecommendationReviewService(
            RecommendationRepository recommendationRepository,
            RecommendationEvidenceRepository evidenceRepository,
            AgentServiceClient agentServiceClient
    ) {
        this.recommendationRepository = recommendationRepository;
        this.evidenceRepository = evidenceRepository;
        this.agentServiceClient = agentServiceClient;
    }

    public AgentRecommendationReviewResponse review(AgentRecommendationReviewRequest request) {
        Recommendation recommendation = recommendationRepository
                .findWithAccountAndResourceById(request.recommendationId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Recommendation not found"
                ));

        if (recommendation.getAwsAccount() == null
                || !request.accountId().equals(recommendation.getAwsAccount().getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recommendation not found");
        }

        agentServiceClient.ensureConfigured();
        Map<String, Object> snapshot = toReviewSnapshot(recommendation);
        var review = agentServiceClient.reviewRecommendation(
                new AgentServiceRecommendationReviewRequest(snapshot)
        );
        return toResponse(review);
    }

    private Map<String, Object> toReviewSnapshot(Recommendation recommendation) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("recommendation_type", recommendation.getRecommendationType());
        snapshot.put("title", recommendation.getTitle());
        snapshot.put("description", recommendation.getDescription());
        snapshot.put("current_configuration", recommendation.getCurrentConfiguration());
        snapshot.put("recommended_configuration", recommendation.getRecommendedConfiguration());
        snapshot.put("current_monthly_cost", recommendation.getCurrentMonthlyCost());
        snapshot.put("estimated_monthly_cost", recommendation.getEstimatedMonthlyCost());
        snapshot.put("estimated_monthly_savings", recommendation.getEstimatedMonthlySavings());
        snapshot.put("estimated_annual_savings", recommendation.getEstimatedAnnualSavings());
        snapshot.put("confidence_score", recommendation.getConfidenceScore());
        snapshot.put("risk_level", recommendation.getRiskLevel());
        snapshot.put("environment", recommendation.getEnvironment());
        snapshot.put("production_dependency", recommendation.getProductionDependency());
        snapshot.put("terraform_managed", recommendation.getTerraformManaged());
        snapshot.put("reasoning", recommendation.getReasoning());
        snapshot.put("status", recommendation.getStatus());

        var evidence = new ArrayList<Map<String, Object>>();
        for (RecommendationEvidence item : evidenceRepository
                .findByRecommendation_Id(recommendation.getId())) {
            Map<String, Object> evidenceItem = new LinkedHashMap<>();
            evidenceItem.put("evidence_type", item.getEvidenceType());
            evidenceItem.put("metric_name", item.getMetricName());
            evidenceItem.put("metric_value", item.getMetricValue());
            evidenceItem.put("unit", item.getMetricUnit());
            evidenceItem.put("observation_start", item.getObservationStart());
            evidenceItem.put("observation_end", item.getObservationEnd());
            evidenceItem.put("description", item.getDescription());
            evidence.add(evidenceItem);
        }
        snapshot.put("evidence", evidence);
        return snapshot;
    }

    private AgentRecommendationReviewResponse toResponse(
            AgentServiceRecommendationReviewResponse review
    ) {
        return new AgentRecommendationReviewResponse(
                review.validationStatus(),
                review.technicallyValid(),
                review.confidenceAdjustment(),
                review.reasoning(),
                review.missingEvidence(),
                review.suggestedAction(),
                review.safetyConcerns()
        );
    }
}
