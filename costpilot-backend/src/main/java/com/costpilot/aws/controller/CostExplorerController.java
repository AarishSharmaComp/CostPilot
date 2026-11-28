package com.costpilot.aws.controller;

import com.costpilot.aws.service.CostExplorerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/aws/costs")
public class CostExplorerController {

    private final CostExplorerService costExplorerService;

    public CostExplorerController(CostExplorerService costExplorerService) {
        this.costExplorerService = costExplorerService;
    }

    @GetMapping("/recent")
    public List<String> getRecentCosts(@RequestParam UUID accountId) {
        return costExplorerService.getRecentCosts(accountId);
    }

    @GetMapping("/forecast")
    public Map<String, Object> getCurrentMonthForecast(
            @RequestParam UUID accountId
    ) {

        double actualCost =
                costExplorerService.getCurrentMonthActualCost(accountId);

        double remainingForecast =
                costExplorerService.getCurrentMonthForecast(accountId);

        double projectedMonthEnd =
                actualCost + remainingForecast;

        return Map.of(
                "actualMonthToDateCost", actualCost,
                "remainingForecast", remainingForecast,
                "forecastedMonthEndCost", projectedMonthEnd,
                "currency", "USD"
        );
    }
}
