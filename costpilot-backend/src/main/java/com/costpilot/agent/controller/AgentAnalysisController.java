package com.costpilot.agent.controller;

import com.costpilot.agent.dto.AgentAnalyzeRequest;
import com.costpilot.agent.dto.AgentAnalyzeResponse;
import com.costpilot.agent.dto.AgentErrorResponse;
import com.costpilot.agent.service.AgentAnalysisService;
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
public class AgentAnalysisController {

    private final AgentAnalysisService agentAnalysisService;

    public AgentAnalysisController(AgentAnalysisService agentAnalysisService) {
        this.agentAnalysisService = agentAnalysisService;
    }

    @PostMapping("/analyze")
    public AgentAnalyzeResponse analyze(@Valid @RequestBody AgentAnalyzeRequest request) {
        return agentAnalysisService.analyze(request);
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
