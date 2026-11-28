package com.costpilot.agent.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AgentBillingRecord(
        LocalDate billingDate,
        String serviceName,
        BigDecimal unblendedCost,
        String currency,
        String recordType
) {
}
