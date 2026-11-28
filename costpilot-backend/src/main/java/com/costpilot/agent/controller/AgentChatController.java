package com.costpilot.agent.controller;

import com.costpilot.agent.dto.AgentChatRequest;
import com.costpilot.agent.dto.AgentChatResponse;
import com.costpilot.agent.dto.AgentErrorResponse;
import com.costpilot.agent.service.AgentChatService;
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
public class AgentChatController {

    private final AgentChatService agentChatService;

    public AgentChatController(AgentChatService agentChatService) {
        this.agentChatService = agentChatService;
    }

    @PostMapping("/chat")
    public AgentChatResponse chat(@Valid @RequestBody AgentChatRequest request) {
        return agentChatService.chat(request);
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
