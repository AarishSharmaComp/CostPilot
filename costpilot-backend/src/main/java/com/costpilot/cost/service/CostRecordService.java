package com.costpilot.cost.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.service.AwsEc2ClientFactory;
import com.costpilot.cost.entity.CostRecord;
import com.costpilot.cost.repository.CostRecordRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.costexplorer.model.CostExplorerException;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class CostRecordService {

    private final AwsEc2ClientFactory awsEc2ClientFactory;
    private final CostRecordRepository costRecordRepository;
    private final AwsAccountRepository awsAccountRepository;
    private final Clock clock;

    @Autowired
    public CostRecordService(
            AwsEc2ClientFactory awsEc2ClientFactory,
            CostRecordRepository costRecordRepository,
            AwsAccountRepository awsAccountRepository
    ) {
        this(
                awsEc2ClientFactory,
                costRecordRepository,
                awsAccountRepository,
                Clock.systemUTC()
        );
    }

    CostRecordService(
            AwsEc2ClientFactory awsEc2ClientFactory,
            CostRecordRepository costRecordRepository,
            AwsAccountRepository awsAccountRepository,
            Clock clock
    ) {
        this.awsEc2ClientFactory = awsEc2ClientFactory;
        this.costRecordRepository = costRecordRepository;
        this.awsAccountRepository = awsAccountRepository;
        this.clock = clock;
    }

    @Transactional
    public int syncCosts(UUID awsAccountId) {
        if (awsAccountId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }
        AwsAccount awsAccount;
        try {
            // This row-level lock is held by the surrounding transaction until
            // commit/rollback. Acquire it before AWS retrieval so a slower older
            // snapshot cannot replace a newer overlapping sync. The shared
            // PostgreSQL lock also coordinates separate application instances.
            awsAccount = awsAccountRepository.findByIdForUpdate(awsAccountId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "AWS account not found"
                    ));
        } catch (DataAccessException exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Cost synchronization could not acquire the account lock"
            );
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate startDate = today.withDayOfMonth(1).minusMonths(5);
        // Cost Explorer's end date is exclusive. Add one day so today's row is
        // included in the month-to-date window and in the matching DB replacement.
        LocalDate endDateExclusive = today.plusDays(1);

        GetCostAndUsageRequest request = buildRequest(
                awsAccount,
                startDate,
                endDateExclusive
        );
        List<List<ResultByTime>> resultPages = fetchAllPages(awsAccount, request);
        ValidatedCostData completeData = validateAndTransform(
                awsAccount,
                resultPages,
                startDate,
                endDateExclusive
        );

        // Retrieval and validation finish before the first write. The transaction
        // and account lock make all finalized account/date replacements atomic.
        try {
            for (LocalDate billingDate : completeData.finalizedDates()) {
                costRecordRepository.deleteSyncedCostRecordsForDate(awsAccountId, billingDate);
            }
            if (!completeData.records().isEmpty()) {
                costRecordRepository.saveAll(completeData.records());
            }
        } catch (DataAccessException exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Cost synchronization persistence failed; the transaction was rolled back"
            );
        }
        return completeData.records().size();
    }

    private GetCostAndUsageRequest buildRequest(
            AwsAccount awsAccount,
            LocalDate startDate,
            LocalDate endDateExclusive
    ) {
        GroupDefinition serviceGroup = GroupDefinition.builder()
                .type(GroupDefinitionType.DIMENSION)
                .key("SERVICE")
                .build();
        GroupDefinition recordTypeGroup = GroupDefinition.builder()
                .type(GroupDefinitionType.DIMENSION)
                .key("RECORD_TYPE")
                .build();

        return GetCostAndUsageRequest.builder()
                .timePeriod(DateInterval.builder()
                        .start(startDate.toString())
                        .end(endDateExclusive.toString())
                        .build())
                .granularity("DAILY")
                .metrics("UnblendedCost")
                .groupBy(serviceGroup, recordTypeGroup)
                // A management-account role can see organization-wide charges.
                // Scope every sync to the exact AWS account represented by the
                // selected CostPilot account before storing any returned rows.
                .filter(Expression.builder()
                        .dimensions(DimensionValues.builder()
                                .key(Dimension.LINKED_ACCOUNT)
                                .values(awsAccount.getAccountId())
                                .build())
                        .build())
                .build();
    }

    private List<List<ResultByTime>> fetchAllPages(
            AwsAccount awsAccount,
            GetCostAndUsageRequest baseRequest
    ) {
        List<List<ResultByTime>> pages = new ArrayList<>();
        Set<String> paginationTokens = new HashSet<>();
        String pageToken = null;

        try (CostExplorerClient client =
                     awsEc2ClientFactory.createCostExplorerClient(awsAccount)) {
            while (true) {
                GetCostAndUsageResponse response = client.getCostAndUsage(
                        baseRequest.toBuilder().nextPageToken(pageToken).build()
                );
                if (response == null || response.resultsByTime() == null) {
                    throw invalidAwsResponse();
                }
                pages.add(response.resultsByTime());

                String nextToken = response.nextPageToken();
                // AWS pagination tokens are opaque. Only an omitted token means
                // there is no next page; even an empty or whitespace token must
                // be forwarded exactly as returned.
                if (nextToken == null) {
                    return pages;
                }
                if (!paginationTokens.add(nextToken)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_GATEWAY,
                            "Cost Explorer returned a repeated pagination token"
                    );
                }
                pageToken = nextToken;
            }
        } catch (CostExplorerException exception) {
            String errorCode = exception.awsErrorDetails() == null
                    ? null
                    : exception.awsErrorDetails().errorCode();
            if (exception.statusCode() == 403
                    || (errorCode != null
                    && (errorCode.toLowerCase(Locale.ROOT).contains("accessdenied")
                    || errorCode.equals("UnauthorizedOperation")))) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "AWS denied Cost Explorer access for the configured account role"
                );
            }
            throw retrievalFailed();
        } catch (SdkException | IllegalArgumentException | IllegalStateException exception) {
            throw retrievalFailed();
        }
    }

    private ValidatedCostData validateAndTransform(
            AwsAccount awsAccount,
            List<List<ResultByTime>> resultPages,
            LocalDate startDate,
            LocalDate endDateExclusive
    ) {
        if (resultPages.isEmpty()
                || resultPages.stream().allMatch(List::isEmpty)) {
            throw invalidAwsResponse();
        }

        List<CostRecord> records = new ArrayList<>();
        Set<String> currencies = new HashSet<>();
        Set<CostRecordKey> rowKeys = new HashSet<>();
        Set<LocalDate> representedDates = new HashSet<>();
        Set<LocalDate> finalizedDates = new TreeSet<>();
        Set<LocalDate> datesWithEmptyGroups = new HashSet<>();
        Set<LocalDate> datesWithGroups = new HashSet<>();
        Map<LocalDate, Boolean> estimatedByDate = new HashMap<>();
        for (List<ResultByTime> page : resultPages) {
            Set<LocalDate> pageDates = new HashSet<>();
            for (ResultByTime result : page) {
                if (result == null || result.timePeriod() == null
                        || result.timePeriod().start() == null
                        || result.timePeriod().end() == null
                        || result.groups() == null) {
                    throw invalidAwsResponse();
                }

                LocalDate billingDate;
                LocalDate resultEnd;
                try {
                    billingDate = LocalDate.parse(result.timePeriod().start());
                    resultEnd = LocalDate.parse(result.timePeriod().end());
                } catch (DateTimeParseException exception) {
                    throw invalidAwsResponse();
                }
                if (!pageDates.add(billingDate)) {
                    // A page must not repeat a daily period. The same date can occur
                    // on separate pages when AWS divides grouped rows across pages;
                    // row-level duplicate detection below rejects overlap.
                    throw invalidAwsResponse();
                }
                if (billingDate.isBefore(startDate)
                        || !billingDate.isBefore(endDateExclusive)
                        || !resultEnd.equals(billingDate.plusDays(1))
                        || resultEnd.isAfter(endDateExclusive)) {
                    throw invalidAwsResponse();
                }

                boolean estimated = Boolean.TRUE.equals(result.estimated());
                Boolean previousEstimated = estimatedByDate.putIfAbsent(billingDate, estimated);
                if (previousEstimated != null && previousEstimated != estimated) {
                    throw invalidAwsResponse();
                }
                representedDates.add(billingDate);
                if (!estimated) {
                    finalizedDates.add(billingDate);
                }

                if (result.groups().isEmpty()) {
                    if (!datesWithEmptyGroups.add(billingDate)
                            || datesWithGroups.contains(billingDate)) {
                        throw invalidAwsResponse();
                    }
                } else if (datesWithEmptyGroups.contains(billingDate)) {
                    // An empty period explicitly indicates no grouped cost. A second
                    // page claiming groups for that same period is contradictory.
                    throw invalidAwsResponse();
                } else {
                    datesWithGroups.add(billingDate);
                }

                for (Group group : result.groups()) {
                    if (group == null || group.metrics() == null
                            || group.keys() == null || group.keys().size() != 2) {
                        throw invalidAwsResponse();
                    }
                    MetricValue cost = group.metrics().get("UnblendedCost");
                    if (cost == null || cost.amount() == null
                            || cost.unit() == null || cost.unit().isBlank()) {
                        throw invalidAwsResponse();
                    }

                    BigDecimal amount;
                    try {
                        amount = new BigDecimal(cost.amount().trim());
                    } catch (NumberFormatException exception) {
                        throw invalidAwsResponse();
                    }
                    String currency = cost.unit().trim().toUpperCase(Locale.ROOT);
                    currencies.add(currency);
                    if (currencies.size() > 1) {
                        throw new ResponseStatusException(
                                HttpStatus.BAD_GATEWAY,
                                "Cost Explorer returned inconsistent currencies for this account"
                        );
                    }

                    List<String> keys = group.keys();
                    String serviceName = dimensionOrUnknown(keys, 0);
                    String recordType = dimensionOrUnknown(keys, 1);
                    if (!rowKeys.add(new CostRecordKey(billingDate, serviceName, recordType))) {
                        throw invalidAwsResponse();
                    }

                    if (!estimated) {
                        CostRecord record = new CostRecord();
                        record.setAwsAccount(awsAccount);
                        record.setServiceName(serviceName);
                        record.setRecordType(recordType);
                        record.setBillingDate(billingDate);
                        record.setUnblendedCost(amount);
                        record.setCurrency(currency);
                        record.setCreatedAt(LocalDateTime.now(clock));
                        records.add(record);
                    }
                }
            }
        }

        for (LocalDate expectedDate = startDate;
             expectedDate.isBefore(endDateExclusive);
             expectedDate = expectedDate.plusDays(1)) {
            if (!representedDates.contains(expectedDate)) {
                throw invalidAwsResponse();
            }
        }
        return new ValidatedCostData(records, finalizedDates);
    }

    private ResponseStatusException invalidAwsResponse() {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Cost Explorer returned an incomplete or invalid billing response"
        );
    }

    private String dimensionOrUnknown(List<String> keys, int index) {
        if (keys.size() <= index || keys.get(index) == null || keys.get(index).isBlank()) {
            return "Unknown";
        }
        return keys.get(index);
    }

    private ResponseStatusException retrievalFailed() {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Cost Explorer billing data retrieval failed for the configured account"
        );
    }

    private record CostRecordKey(LocalDate billingDate, String serviceName, String recordType) {
    }

    private record ValidatedCostData(List<CostRecord> records, Set<LocalDate> finalizedDates) {
    }
}
