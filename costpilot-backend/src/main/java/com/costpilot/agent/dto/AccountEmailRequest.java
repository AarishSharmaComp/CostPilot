package com.costpilot.agent.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record AccountEmailRequest(
        @Size(max = 500) String instructions,
        @NotEmpty @Size(max = 3) Set<@NotBlank String> sections
) {
}
