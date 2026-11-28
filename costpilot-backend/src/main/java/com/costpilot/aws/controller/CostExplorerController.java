package com.costpilot.aws.controller;

import com.costpilot.aws.service.CostExplorerService;
import com.costpilot.aws.dto.CostForecastResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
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
    public CostForecastResponse getCurrentMonthForecast(
            @RequestParam UUID accountId
    ) {
        return costExplorerService.getCurrentMonthForecast(accountId);
    }
}
