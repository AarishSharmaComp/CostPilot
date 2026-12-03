package com.costpilot.aws.service;

import com.costpilot.aws.dto.CostForecastResponse;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.repository.AwsAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.costexplorer.model.DateInterval;
import software.amazon.awssdk.services.costexplorer.model.Dimension;
import software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageRequest;
import software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageResponse;
import software.amazon.awssdk.services.costexplorer.model.GetCostForecastRequest;
import software.amazon.awssdk.services.costexplorer.model.GetCostForecastResponse;
import software.amazon.awssdk.services.costexplorer.model.Group;
import software.amazon.awssdk.services.costexplorer.model.MetricValue;
import software.amazon.awssdk.services.costexplorer.model.ResultByTime;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CostExplorerServiceTest {

    private AwsEc2ClientFactory clientFactory;
    private AwsAccountRepository accountRepository;
    private CostExplorerClient costExplorerClient;
    private CostExplorerService service;
    private AwsAccount account;

    @BeforeEach
    void setUp() {
        clientFactory = mock(AwsEc2ClientFactory.class);
        accountRepository = mock(AwsAccountRepository.class);
        costExplorerClient = mock(CostExplorerClient.class);
        service = new CostExplorerService(clientFactory, accountRepository);
        account = new AwsAccount();
        account.setId(UUID.randomUUID());
        account.setAccountId("123456789012");
        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
        when(clientFactory.createCostExplorerClient(account)).thenReturn(costExplorerClient);
    }

    @Test
    void forecastResponseUsesTheCurrencyReturnedByCostExplorer() {
        stubCostExplorerAmounts("12.50", "EUR", "7.25", "EUR");

        CostForecastResponse response = service.getCurrentMonthForecast(account.getId());

        assertEquals(new BigDecimal("12.50"), response.actualMonthToDateCost());
        assertEquals(new BigDecimal("7.25"), response.remainingForecast());
        assertEquals(new BigDecimal("19.75"), response.forecastedMonthEndCost());
        assertEquals("EUR", response.currency());
    }

    @Test
    void forecastDoesNotAddAmountsWithDifferentCurrencies() {
        stubCostExplorerAmounts("12.50", "USD", "7.25", "EUR");

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCurrentMonthForecast(account.getId())
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test
    void actualAndForecastQueriesAreScopedToTheSelectedLinkedAccount() {
        stubCostExplorerAmounts("12.50", "USD", "7.25", "USD");

        service.getCurrentMonthForecast(account.getId());

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> actualRequest =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        org.mockito.ArgumentCaptor<GetCostForecastRequest> forecastRequest =
                org.mockito.ArgumentCaptor.forClass(GetCostForecastRequest.class);
        verify(costExplorerClient).getCostAndUsage(actualRequest.capture());
        verify(costExplorerClient).getCostForecast(forecastRequest.capture());
        assertLinkedAccountFilter(actualRequest.getValue().filter());
        assertLinkedAccountFilter(forecastRequest.getValue().filter());
    }

    @Test
    void recentCostQueryIsScopedToTheSelectedLinkedAccount() {
        MetricValue cost = MetricValue.builder().amount("2.50").unit("USD").build();
        Group group = Group.builder()
                .keys("Amazon EC2")
                .metrics(Map.of("UnblendedCost", cost))
                .build();
        ResultByTime result = ResultByTime.builder()
                .timePeriod(DateInterval.builder().start("2026-12-01").end("2026-12-02").build())
                .groups(group)
                .build();
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(GetCostAndUsageResponse.builder().resultsByTime(result).build());

        service.getRecentCosts(account.getId());

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> request =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient).getCostAndUsage(request.capture());
        assertLinkedAccountFilter(request.getValue().filter());
    }

    private void assertLinkedAccountFilter(
            software.amazon.awssdk.services.costexplorer.model.Expression filter
    ) {
        assertEquals(Dimension.LINKED_ACCOUNT, filter.dimensions().key());
        assertEquals(List.of("123456789012"), filter.dimensions().values());
    }

    private void stubCostExplorerAmounts(
            String actualAmount,
            String actualCurrency,
            String forecastAmount,
            String forecastCurrency
    ) {
        MetricValue actual = MetricValue.builder()
                .amount(actualAmount)
                .unit(actualCurrency)
                .build();
        ResultByTime result = ResultByTime.builder()
                .timePeriod(DateInterval.builder().start("2026-11-01").end("2026-11-30").build())
                .total(Map.of("UnblendedCost", actual))
                .build();
        when(costExplorerClient.getCostAndUsage(any(software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageRequest.class)))
                .thenReturn(GetCostAndUsageResponse.builder().resultsByTime(result).build());
        MetricValue forecast = MetricValue.builder()
                .amount(forecastAmount)
                .unit(forecastCurrency)
                .build();
        when(costExplorerClient.getCostForecast(any(software.amazon.awssdk.services.costexplorer.model.GetCostForecastRequest.class)))
                .thenReturn(GetCostForecastResponse.builder().total(forecast).build());
    }
}
