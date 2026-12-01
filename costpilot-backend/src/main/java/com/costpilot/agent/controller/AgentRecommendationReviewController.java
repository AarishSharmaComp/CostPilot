package com.costpilot.agent.controller;

import com.costpilot.agent.dto.AgentErrorResponse;
import com.costpilot.agent.dto.AgentRecommendationReviewRequest;
import com.costpilot.agent.dto.AgentRecommendationReviewResponse;
import com.costpilot.agent.service.AgentRecommendationReviewService;
import com.costpilot.agent.service.AgentServiceUnavailableException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/agent")
public class AgentRecommendationReviewController {

    private final AgentRecommendationReviewService reviewService;

    public AgentRecommendationReviewController(AgentRecommendationReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @PostMapping("/validate-recommendation")
    public AgentRecommendationReviewResponse validateRecommendation(
            @Valid @RequestBody AgentRecommendationReviewRequest request
    ) {
        return reviewService.review(request);
    }

    @ExceptionHandler(AgentServiceUnavailableException.class)
    public ResponseEntity<AgentErrorResponse> agentUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new AgentErrorResponse(
                        "agent_unavailable",
                        "The AI agent is temporarily unavailable. Please try again shortly."
                ));
    }
}
