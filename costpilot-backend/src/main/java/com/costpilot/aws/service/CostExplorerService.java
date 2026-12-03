package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.dto.CostForecastResponse;
import com.costpilot.aws.repository.AwsAccountRepository;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.costexplorer.model.DateInterval;
import software.amazon.awssdk.services.costexplorer.model.Dimension;
import software.amazon.awssdk.services.costexplorer.model.DimensionValues;
import software.amazon.awssdk.services.costexplorer.model.Expression;
import software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageRequest;
import software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageResponse;
import software.amazon.awssdk.services.costexplorer.model.Group;
import software.amazon.awssdk.services.costexplorer.model.GroupDefinition;
import software.amazon.awssdk.services.costexplorer.model.GroupDefinitionType;
import software.amazon.awssdk.services.costexplorer.model.MetricValue;
import software.amazon.awssdk.services.costexplorer.model.ResultByTime;

import software.amazon.awssdk.services.costexplorer.model.GetCostForecastRequest;
import software.amazon.awssdk.services.costexplorer.model.GetCostForecastResponse;
import software.amazon.awssdk.services.costexplorer.model.Granularity;
import software.amazon.awssdk.services.costexplorer.model.Metric;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CostExplorerService {

    private final AwsEc2ClientFactory awsEc2ClientFactory;
    private final AwsAccountRepository awsAccountRepository;

    public CostExplorerService(
            AwsEc2ClientFactory awsEc2ClientFactory,
            AwsAccountRepository awsAccountRepository
    ) {
        this.awsEc2ClientFactory = awsEc2ClientFactory;
        this.awsAccountRepository = awsAccountRepository;
    }

    public List<String> getRecentCosts(UUID awsAccountId) {

        AwsAccount account = getAccount(awsAccountId);

        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(7);

        DateInterval timePeriod = DateInterval.builder()
                .start(startDate.toString())
                .end(endDate.toString())
                .build();

        GroupDefinition groupDefinition = GroupDefinition.builder()
                .type(GroupDefinitionType.DIMENSION)
                .key("SERVICE")
                .build();

        GetCostAndUsageRequest request = GetCostAndUsageRequest.builder()
                .timePeriod(timePeriod)
                .granularity("DAILY")
                .metrics("UnblendedCost", "AmortizedCost", "NetUnblendedCost")
                .groupBy(groupDefinition)
                .filter(linkedAccountFilter(account))
                .build();

        GetCostAndUsageResponse response;
        try (CostExplorerClient costExplorerClient =
                     awsEc2ClientFactory.createCostExplorerClient(account)) {
            response = costExplorerClient.getCostAndUsage(request);
        }

        List<String> results = new ArrayList<>();

        for (ResultByTime result : response.resultsByTime()) {

            String date = result.timePeriod().start();

            for (Group group : result.groups()) {

                MetricValue cost =
                        group.metrics().get("UnblendedCost");

                if (cost != null) {
                    results.add(
                            date
                                    + " | "
                                    + group.keys()
                                    + " | "
                                    + cost.amount()
                                    + " "
                                    + cost.unit()
                    );
                }
            }
        }

        return results;
    }
    public CostForecastResponse getCurrentMonthForecast(UUID awsAccountId) {
        AwsAccount account = getAccount(awsAccountId);
        LocalDate today = LocalDate.now();

        GetCostAndUsageRequest actualRequest = GetCostAndUsageRequest.builder()
                .timePeriod(DateInterval.builder()
                        .start(today.withDayOfMonth(1).toString())
                        .end(today.plusDays(1).toString())
                        .build())
                .granularity(Granularity.MONTHLY)
                .metrics("UnblendedCost")
                .filter(linkedAccountFilter(account))
                .build();

        GetCostForecastRequest forecastRequest = GetCostForecastRequest.builder()
                .timePeriod(DateInterval.builder()
                        .start(today.toString())
                        .end(today.plusMonths(1).withDayOfMonth(1).toString())
                        .build())
                .metric(Metric.UNBLENDED_COST)
                .granularity(Granularity.MONTHLY)
                .filter(linkedAccountFilter(account))
                .build();

        BigDecimal actualCost = BigDecimal.ZERO;
        String actualCurrency = null;
        BigDecimal remainingForecast;
        String forecastCurrency;
        try (CostExplorerClient costExplorerClient =
                     awsEc2ClientFactory.createCostExplorerClient(account)) {
            GetCostAndUsageResponse actualResponse =
                    costExplorerClient.getCostAndUsage(actualRequest);
            for (ResultByTime result : actualResponse.resultsByTime()) {
                MetricValue value = result.total().get("UnblendedCost");
                if (value == null || value.amount() == null) {
                    continue;
                }
                String unit = normalizeCurrency(value.unit());
                if (unit == null) {
                    throw currencyUnavailable();
                }
                if (actualCurrency != null && !actualCurrency.equals(unit)) {
                    throw currenciesDiffer();
                }
                actualCurrency = unit;
                BigDecimal amount = new BigDecimal(value.amount());
                if (amount.signum() > 0) {
                    actualCost = actualCost.add(amount);
                }
            }

            GetCostForecastResponse forecastResponse =
                    costExplorerClient.getCostForecast(forecastRequest);
            MetricValue forecastValue = forecastResponse.total();
            if (forecastValue == null || forecastValue.amount() == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Cost Explorer returned no forecast amount"
                );
            }
            forecastCurrency = normalizeCurrency(forecastValue.unit());
            if (forecastCurrency == null) {
                throw currencyUnavailable();
            }
            remainingForecast = new BigDecimal(forecastValue.amount());
        }

        if (actualCurrency != null && !actualCurrency.equals(forecastCurrency)) {
            throw currenciesDiffer();
        }
        BigDecimal projectedCost = actualCost.add(remainingForecast);
        return new CostForecastResponse(
                actualCost,
                remainingForecast,
                projectedCost,
                forecastCurrency
        );
    }

    private String normalizeCurrency(String currency) {
        return currency == null || currency.isBlank()
                ? null
                : currency.trim().toUpperCase(Locale.ROOT);
    }

    private Expression linkedAccountFilter(AwsAccount account) {
        return Expression.builder()
                .dimensions(DimensionValues.builder()
                        .key(Dimension.LINKED_ACCOUNT)
                        .values(account.getAccountId())
                        .build())
                .build();
    }

    private ResponseStatusException currencyUnavailable() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Cost Explorer did not provide a currency for this account"
        );
    }

    private ResponseStatusException currenciesDiffer() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Cost Explorer returned different currencies for this account"
        );
    }

    private AwsAccount getAccount(UUID awsAccountId) {
        return awsAccountRepository.findById(awsAccountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "AWS account not found"
                ));
    }
}
