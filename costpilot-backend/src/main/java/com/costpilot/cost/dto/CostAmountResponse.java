package com.costpilot.cost.dto;

import java.math.BigDecimal;

public record CostAmountResponse(BigDecimal amount, String currency) {
}
