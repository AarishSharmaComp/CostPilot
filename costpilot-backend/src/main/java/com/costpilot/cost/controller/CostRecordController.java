package com.costpilot.cost.controller;

import com.costpilot.aws.service.CostExplorerService;
import com.costpilot.cost.dto.CostAmountResponse;
import com.costpilot.cost.dto.CostRecordResponse;
import com.costpilot.cost.dto.CostSummaryResponse;
import com.costpilot.cost.dto.CostTrendResponse;
import com.costpilot.cost.dto.ServiceCostResponse;
import com.costpilot.cost.service.CostQueryService;
import com.costpilot.cost.service.CostRecordService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/aws/costs")
public class CostRecordController {

    private final CostRecordService costRecordService;
    private final CostQueryService costQueryService;
    private final CostExplorerService costExplorerService;

    public CostRecordController(
            CostRecordService costRecordService,
            CostQueryService costQueryService,
            CostExplorerService costExplorerService
    ) {
        this.costRecordService = costRecordService;
        this.costQueryService = costQueryService;
        this.costExplorerService = costExplorerService;
    }

    @PostMapping("/sync/{accountId}")
    public String syncCosts(@PathVariable UUID accountId) {

        int savedCount = costRecordService.syncCosts(accountId);

        return "Synchronized " + savedCount + " cost records";
    }

    @GetMapping
    public List<CostRecordResponse> getAllCosts(
            @RequestParam UUID accountId
    ) {
        return costQueryService.getAllCosts(accountId);
    }

    @GetMapping("/account/{accountId}")
    public List<CostRecordResponse> getCostsByAccount(
            @PathVariable UUID accountId
    ) {
        return costQueryService.getCostsByAccount(accountId);
    }
    @GetMapping("/summary")
    public CostSummaryResponse getCostSummary(
            @RequestParam UUID accountId
    ) {
        return costQueryService.getCostSummary(accountId);
    }
    @GetMapping("/service-breakdown")
    public List<ServiceCostResponse> getServiceCostBreakdown(
            @RequestParam UUID accountId
    ) {
        return costQueryService.getServiceCostBreakdown(accountId);
    }
    @GetMapping("/trend")
    public List<CostTrendResponse> getCostTrend(
            @RequestParam UUID accountId,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "false") boolean currentMonth
    ) {
        return costExplorerService.getCostTrend(accountId, days, currentMonth);
    }
    @GetMapping("/monthly-usage")
    public CostAmountResponse getMonthlyUsage(
            @RequestParam UUID accountId
    ) {
        return costQueryService.getMonthlyGrossUsage(accountId);
    }
    @GetMapping("/gross-usage")
    public CostAmountResponse getGrossUsage(
            @RequestParam UUID accountId,
            @RequestParam(defaultValue = "30") int days
    ) {
        return costQueryService.getGrossUsage(accountId, days);
    }
    
}
