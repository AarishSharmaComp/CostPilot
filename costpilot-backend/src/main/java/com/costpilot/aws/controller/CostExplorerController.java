package com.costpilot.aws.controller;

import com.costpilot.aws.service.CostExplorerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/aws/costs")
public class CostExplorerController {

    private final CostExplorerService costExplorerService;

    public CostExplorerController(CostExplorerService costExplorerService) {
        this.costExplorerService = costExplorerService;
    }

    @GetMapping("/recent")
    public List<String> getRecentCosts() {
        return costExplorerService.getRecentCosts();
    }

    @GetMapping("/forecast")
    public Map<String, Object> getCurrentMonthForecast() {

        double actualCost =
                costExplorerService.getCurrentMonthActualCost();

        double remainingForecast =
                costExplorerService.getCurrentMonthForecast();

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