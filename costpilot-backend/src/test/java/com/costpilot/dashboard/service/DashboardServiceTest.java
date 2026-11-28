package com.costpilot.dashboard.service;

import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.cost.dto.CostAmountResponse;
import com.costpilot.cost.dto.CostSummaryResponse;
import com.costpilot.cost.service.CostQueryService;
import com.costpilot.dashboard.dto.DashboardResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DashboardServiceTest {

    private CostQueryService costQueryService;
    private AwsResourceRepository awsResourceRepository;
    private DashboardService service;

    @BeforeEach
    void setUp() {
        costQueryService = mock(CostQueryService.class);
        awsResourceRepository = mock(AwsResourceRepository.class);
        service = new DashboardService(costQueryService, awsResourceRepository);
    }

    @Test
    void dashboardUsesSelectedAccountForEveryAggregationAndResourceCount() {
        UUID accountId = UUID.randomUUID();
        when(costQueryService.getCostSummary(accountId)).thenReturn(
                new CostSummaryResponse(BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.TEN, "USD", 1));
        when(costQueryService.getMonthlyGrossUsage(accountId)).thenReturn(
                new CostAmountResponse(new BigDecimal("4.00"), "USD"));
        when(costQueryService.getCostTrend(accountId, 30)).thenReturn(List.of());
        when(costQueryService.getServiceCostBreakdown(accountId)).thenReturn(List.of());
        when(awsResourceRepository.countByAwsAccount_Id(accountId)).thenReturn(7L);

        DashboardResponse dashboard = service.getDashboard(accountId);

        assertEquals(new BigDecimal("4.00"), dashboard.getMonthlyUsage());
        assertEquals("USD", dashboard.getCurrency());
        assertEquals(7L, dashboard.getResourceCount());
        verify(costQueryService).getCostSummary(accountId);
        verify(costQueryService).getMonthlyGrossUsage(accountId);
        verify(costQueryService).getCostTrend(accountId, 30);
        verify(costQueryService).getServiceCostBreakdown(accountId);
        verify(awsResourceRepository).countByAwsAccount_Id(accountId);
        verify(awsResourceRepository, never()).count();
    }
}
