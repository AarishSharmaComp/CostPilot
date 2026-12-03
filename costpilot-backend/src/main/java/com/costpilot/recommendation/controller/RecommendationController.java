package com.costpilot.recommendation.controller;

import com.costpilot.recommendation.dto.RecommendationResponse;
import com.costpilot.recommendation.dto.RecommendationDecisionRequest;
import com.costpilot.recommendation.dto.RecommendationResizeActionResponse;
import com.costpilot.recommendation.service.RecommendationDecisionService;
import com.costpilot.recommendation.service.RecommendationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/recommendations")
public class RecommendationController {

    private final RecommendationService recommendationService;
    private final RecommendationDecisionService decisionService;

    public RecommendationController(
            RecommendationService recommendationService,
            RecommendationDecisionService decisionService
    ) {
        this.recommendationService = recommendationService;
        this.decisionService = decisionService;
    }

    @GetMapping
    public List<RecommendationResponse> getAllRecommendations() {
        return recommendationService.getAllRecommendations();
    }

    @GetMapping("/account/{accountId}")
    public List<RecommendationResponse> getRecommendationsByAccount(
            @PathVariable UUID accountId
    ) {
        return recommendationService
                .getRecommendationsByAccount(accountId);
    }

    @GetMapping("/resource/{resourceId}")
    public List<RecommendationResponse> getRecommendationsByResource(
            @PathVariable UUID resourceId
    ) {
        return recommendationService
                .getRecommendationsByResource(resourceId);
    }

    @GetMapping("/status/{status}")
    public List<RecommendationResponse> getRecommendationsByStatus(
            @PathVariable String status
    ) {
        return recommendationService
                .getRecommendationsByStatus(status);
    }

    @GetMapping("/{recommendationId}/action")
    public RecommendationResizeActionResponse getAction(
            @PathVariable UUID recommendationId
    ) {
        return decisionService.getAction(recommendationId);
    }

    @PostMapping("/{recommendationId}/approve")
    public ResponseEntity<RecommendationResizeActionResponse> approve(
            @PathVariable UUID recommendationId,
            @RequestBody RecommendationDecisionRequest request,
            Authentication authentication
    ) {
        RecommendationResizeActionResponse action = decisionService.approve(
                recommendationId,
                authentication == null ? null : authentication.getName(),
                request
        );
        return ResponseEntity.accepted().body(action);
    }

    @PostMapping("/{recommendationId}/reject")
    public RecommendationResizeActionResponse reject(
            @PathVariable UUID recommendationId,
            @RequestBody(required = false) RecommendationDecisionRequest request,
            Authentication authentication
    ) {
        return decisionService.reject(
                recommendationId,
                authentication == null ? null : authentication.getName(),
                request
        );
    }
}
