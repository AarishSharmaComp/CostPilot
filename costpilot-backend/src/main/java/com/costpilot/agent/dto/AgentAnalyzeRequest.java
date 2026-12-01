package com.costpilot.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AgentAnalyzeRequest(
        @NotBlank @Size(min = 5, max = 4000) String question,
        @NotNull UUID accountId
) {
}
