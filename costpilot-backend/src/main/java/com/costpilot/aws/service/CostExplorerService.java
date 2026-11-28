package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.repository.AwsAccountRepository;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.costexplorer.model.DateInterval;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
    public double getCurrentMonthForecast(UUID awsAccountId) {

    AwsAccount account = getAccount(awsAccountId);

    LocalDate today = LocalDate.now();

    LocalDate startDate = today;

LocalDate endDate = today.plusMonths(1)
        .withDayOfMonth(1);

    GetCostForecastRequest request =
            GetCostForecastRequest.builder()
                    .timePeriod(
                            DateInterval.builder()
                                    .start(startDate.toString())
                                    .end(endDate.toString())
                                    .build()
                    )
                    .metric(Metric.UNBLENDED_COST)
                    .granularity(Granularity.MONTHLY)
                    .build();

    GetCostForecastResponse response;
    try (CostExplorerClient costExplorerClient =
                 awsEc2ClientFactory.createCostExplorerClient(account)) {
        response = costExplorerClient.getCostForecast(request);
    }

    return Double.parseDouble(
            response.total().amount()
    );
}
public double getCurrentMonthActualCost(UUID awsAccountId) {

    AwsAccount account = getAccount(awsAccountId);

    LocalDate today = LocalDate.now();

    LocalDate startDate = today.withDayOfMonth(1);

    GetCostAndUsageRequest request =
            GetCostAndUsageRequest.builder()
                    .timePeriod(
                            DateInterval.builder()
                                    .start(startDate.toString())
                                    .end(today.plusDays(1).toString())
                                    .build()
                    )
                    .granularity(Granularity.MONTHLY)
                    .metrics("UnblendedCost")
                    .build();

    GetCostAndUsageResponse response;
    try (CostExplorerClient costExplorerClient =
                 awsEc2ClientFactory.createCostExplorerClient(account)) {
        response = costExplorerClient.getCostAndUsage(request);
    }
//             System.out.println("AWS ACTUAL COST RESPONSE:");
// System.out.println(response.resultsByTime());

//     System.out.println("AWS MONTHLY TOTAL:");
// System.out.println(
//         response.resultsByTime()
//                 .stream()
//                 .map(result -> result.total().toString())
//                 .toList()
// );
                    System.out.println("COST RESULTS:");

for (ResultByTime result : response.resultsByTime()) {
    System.out.println("Period: " + result.timePeriod());

    result.total().forEach((metric, value) -> {
        System.out.println(
                metric + " = " + value.amount() + " " + value.unit()
        );
    });
}

    return response.resultsByTime().stream()
    .flatMap(result -> result.total().values().stream())
    .mapToDouble(value -> Double.parseDouble(value.amount()))
    .filter(amount -> amount > 0)
    .sum();
}

    private AwsAccount getAccount(UUID awsAccountId) {
        return awsAccountRepository.findById(awsAccountId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "AWS account not found: " + awsAccountId
                ));
    }
}
