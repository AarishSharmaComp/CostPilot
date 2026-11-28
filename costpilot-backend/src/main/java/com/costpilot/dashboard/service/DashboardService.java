package com.costpilot.dashboard.service;

import com.costpilot.cost.dto.CostSummaryResponse;
import com.costpilot.cost.dto.CostTrendResponse;
import com.costpilot.cost.dto.CostAmountResponse;
import com.costpilot.cost.dto.ServiceCostResponse;
import com.costpilot.cost.service.CostQueryService;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.dashboard.dto.DashboardResponse;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class DashboardService {

    private final CostQueryService costQueryService;
    private final AwsResourceRepository awsResourceRepository;

    public DashboardService(
            CostQueryService costQueryService,
            AwsResourceRepository awsResourceRepository
    ) {
        this.costQueryService = costQueryService;
        this.awsResourceRepository = awsResourceRepository;
    }

    public DashboardResponse getDashboard(UUID accountId) {

        CostSummaryResponse summary =
                costQueryService.getCostSummary(accountId);

        CostAmountResponse monthlyUsage =
                costQueryService.getMonthlyGrossUsage(accountId);

        List<CostTrendResponse> costTrend =
                costQueryService.getCostTrend(accountId, 30);

        List<ServiceCostResponse> serviceBreakdown =
                costQueryService.getServiceCostBreakdown(accountId);

        long resourceCount =
                awsResourceRepository.countByAwsAccount_Id(accountId);

        BigDecimal potentialSavings =
                BigDecimal.ZERO;

        BigDecimal realizedSavings =
                BigDecimal.ZERO;

        return new DashboardResponse(
                monthlyUsage.amount(),
                summary.getCurrency(),
                resourceCount,
                potentialSavings,
                realizedSavings,
                costTrend,
                serviceBreakdown
        );
    }
}
