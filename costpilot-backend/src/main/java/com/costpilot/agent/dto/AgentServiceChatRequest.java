package com.costpilot.agent.dto;

import java.util.List;

public record AgentServiceChatRequest(
        String message,
        List<AgentBillingRecord> billingRecords
) {
}
