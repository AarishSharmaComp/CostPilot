package com.costpilot.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AgentChatRequest(
        @NotBlank @Size(max = 4000) String message,
        @NotNull UUID accountId
) {
}
