package com.costpilot.agent.dto;

import java.time.Instant;

public record AccountEmailResponse(
        String status,
        String recipientEmail,
        String subject,
        Instant sentAt
) {
}
