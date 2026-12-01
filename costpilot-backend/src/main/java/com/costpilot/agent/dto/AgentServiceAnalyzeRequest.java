package com.costpilot.agent.dto;

import java.util.List;

public record AgentServiceAnalyzeRequest(
        String question,
        List<AgentBillingRecord> billingRecords
) {
}
