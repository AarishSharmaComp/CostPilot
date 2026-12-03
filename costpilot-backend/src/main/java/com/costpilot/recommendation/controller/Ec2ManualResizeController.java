package com.costpilot.recommendation.controller;

import com.costpilot.recommendation.dto.ManualResizeOptionsResponse;
import com.costpilot.recommendation.dto.ManualResizeRequest;
import com.costpilot.recommendation.dto.RecommendationResizeActionResponse;
import com.costpilot.recommendation.service.Ec2ManualResizeService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/aws")
public class Ec2ManualResizeController {

    private final Ec2ManualResizeService manualResizeService;

    public Ec2ManualResizeController(Ec2ManualResizeService manualResizeService) {
        this.manualResizeService = manualResizeService;
    }

    @GetMapping("/resources/{resourceId}/resize-options")
    public ManualResizeOptionsResponse options(@PathVariable UUID resourceId) {
        return manualResizeService.getOptions(resourceId);
    }

    @GetMapping("/resources/{resourceId}/resize-action")
    public RecommendationResizeActionResponse latestAction(@PathVariable UUID resourceId) {
        return manualResizeService.getLatestManualAction(resourceId);
    }

    @PostMapping("/resources/{resourceId}/resize")
    public RecommendationResizeActionResponse queue(
            @PathVariable UUID resourceId,
            @RequestBody ManualResizeRequest request,
            Authentication authentication
    ) {
        return manualResizeService.queue(
                resourceId,
                authentication == null ? "ADMIN" : authentication.getName(),
                request
        );
    }

    @GetMapping("/resize-actions/{actionId}")
    public RecommendationResizeActionResponse getAction(@PathVariable UUID actionId) {
        return manualResizeService.getAction(actionId);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleResizeError(ResponseStatusException exception) {
        String message = exception.getReason();
        if (message == null || message.isBlank()) {
            message = "The resize request could not be completed.";
        }
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of(
                        "code", "resize_request_failed",
                        "message", message
                ));
    }
}
