package com.costpilot.aws.dto;

import java.math.BigDecimal;

public record CostForecastResponse(
        BigDecimal actualMonthToDateCost,
        BigDecimal remainingForecast,
        BigDecimal forecastedMonthEndCost,
        String currency
) {
}
