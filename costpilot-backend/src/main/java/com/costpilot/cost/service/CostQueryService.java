package com.costpilot.cost.service;

import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.dto.CostAmountResponse;
import com.costpilot.cost.dto.CostRecordResponse;
import com.costpilot.cost.dto.CostSummaryResponse;
import com.costpilot.cost.dto.CostTrendResponse;
import com.costpilot.cost.dto.ServiceCostResponse;
import com.costpilot.cost.entity.CostRecord;
import com.costpilot.cost.repository.CostRecordRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

@Service
public class CostQueryService {

    private final CostRecordRepository costRecordRepository;
    private final AwsAccountRepository awsAccountRepository;

    public CostQueryService(
            CostRecordRepository costRecordRepository,
            AwsAccountRepository awsAccountRepository
    ) {
        this.costRecordRepository = costRecordRepository;
        this.awsAccountRepository = awsAccountRepository;
    }

    public List<CostRecordResponse> getAllCosts(UUID accountId) {
        return loadAccountRecords(accountId).stream()
                .map(this::toResponse)
                .toList();
    }

    public List<CostRecordResponse> getCostsByAccount(UUID accountId) {
        return getAllCosts(accountId);
    }

    public CostSummaryResponse getCostSummary(UUID accountId) {
        List<CostRecord> records = loadAccountRecords(accountId);

        BigDecimal grossUsage = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        BigDecimal otherAdjustments = BigDecimal.ZERO;

        for (CostRecord record : records) {
            BigDecimal cost = record.getUnblendedCost();
            if (cost == null) {
                continue;
            }

            String recordType = record.getRecordType() == null
                    ? ""
                    : record.getRecordType().trim();

            if (recordType.equalsIgnoreCase("Usage")) {
                if (cost.signum() > 0) {
                    grossUsage = grossUsage.add(cost);
                } else if (cost.signum() < 0) {
                    otherAdjustments = otherAdjustments.add(cost);
                }
            } else if (recordType.equalsIgnoreCase("Credit")) {
                credits = credits.add(cost.abs());
            } else if (recordType.equalsIgnoreCase("Tax")) {
                tax = tax.add(cost);
            } else {
                otherAdjustments = otherAdjustments.add(cost);
            }
        }

        BigDecimal netCost = grossUsage.subtract(credits).add(tax).add(otherAdjustments);
        return new CostSummaryResponse(
                grossUsage,
                credits,
                tax,
                netCost,
                resolveCurrency(records),
                records.size()
        );
    }

    public CostAmountResponse getMonthlyGrossUsage(UUID accountId) {
        LocalDate today = LocalDate.now();
        LocalDate monthStart = today.withDayOfMonth(1);
        List<CostRecord> records = loadAccountRecords(accountId, monthStart, today);
        return new CostAmountResponse(calculateGrossUsage(records), resolveCurrency(records));
    }

    public CostAmountResponse getGrossUsage(UUID accountId, int days) {
        validateDays(days);
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(days - 1L);
        List<CostRecord> records = loadAccountRecords(accountId, startDate, endDate);
        return new CostAmountResponse(calculateGrossUsage(records), resolveCurrency(records));
    }

    public List<CostTrendResponse> getCostTrend(UUID accountId, int days) {
        validateDays(days);
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(days - 1L);
        List<CostRecord> records = loadAccountRecords(accountId, startDate, endDate);
        return buildCostTrend(records, startDate, endDate);
    }

    public List<CostTrendResponse> getCurrentMonthCostTrend(UUID accountId) {
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.withDayOfMonth(1);
        List<CostRecord> records = loadAccountRecords(accountId, startDate, endDate);
        return buildCostTrend(records, startDate, endDate);
    }

    public List<ServiceCostResponse> getServiceCostBreakdown(UUID accountId) {
        List<CostRecord> records = loadAccountRecords(accountId);
        String currency = resolveCurrency(records);
        Map<String, BigDecimal> serviceCosts = new LinkedHashMap<>();

        for (CostRecord record : records) {
            if (!isUsageRecord(record)) {
                continue;
            }
            BigDecimal cost = record.getUnblendedCost();
            if (cost == null || cost.signum() <= 0) {
                continue;
            }
            String serviceName = record.getServiceName();
            if (serviceName == null || serviceName.isBlank()) {
                serviceName = "Unknown";
            }
            serviceCosts.merge(serviceName, cost, BigDecimal::add);
        }

        return serviceCosts.entrySet().stream()
                .map(entry -> new ServiceCostResponse(entry.getKey(), entry.getValue(), currency))
                .toList();
    }

    private List<CostTrendResponse> buildCostTrend(
            List<CostRecord> records,
            LocalDate startDate,
            LocalDate endDate
    ) {
        String currency = resolveCurrency(records);
        Map<LocalDate, BigDecimal> dailyCosts = new TreeMap<>();

        for (CostRecord record : records) {
            LocalDate billingDate = record.getBillingDate();
            BigDecimal cost = record.getUnblendedCost();
            if (billingDate == null || !isUsageRecord(record)
                    || cost == null || cost.signum() <= 0) {
                continue;
            }
            dailyCosts.merge(billingDate, cost, BigDecimal::add);
        }

        List<CostTrendResponse> result = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            result.add(new CostTrendResponse(
                    date,
                    dailyCosts.getOrDefault(date, BigDecimal.ZERO),
                    currency
            ));
        }
        return result;
    }

    private List<CostRecord> loadAccountRecords(UUID accountId) {
        requireAccount(accountId);
        List<CostRecord> records = costRecordRepository.findByAwsAccount_Id(accountId);
        resolveCurrency(records);
        return records;
    }

    private List<CostRecord> loadAccountRecords(
            UUID accountId,
            LocalDate startDate,
            LocalDate endDate
    ) {
        requireAccount(accountId);
        List<CostRecord> records = costRecordRepository
                .findByAwsAccount_IdAndBillingDateBetween(accountId, startDate, endDate);
        resolveCurrency(records);
        return records;
    }

    private void requireAccount(UUID accountId) {
        if (accountId == null || !awsAccountRepository.existsById(accountId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }
    }

    private String resolveCurrency(List<CostRecord> records) {
        String currency = null;
        for (CostRecord record : records) {
            if (record.getUnblendedCost() == null) {
                continue;
            }
            String recordCurrency = record.getCurrency();
            if (recordCurrency == null || recordCurrency.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Cost records for this account contain an amount without a currency"
                );
            }
            recordCurrency = recordCurrency.trim().toUpperCase(Locale.ROOT);
            if (currency != null && !currency.equals(recordCurrency)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Cost records for this account contain multiple currencies; analytics cannot be combined"
                );
            }
            currency = recordCurrency;
        }
        return currency;
    }

    private BigDecimal calculateGrossUsage(List<CostRecord> records) {
        BigDecimal total = BigDecimal.ZERO;
        for (CostRecord record : records) {
            BigDecimal cost = record.getUnblendedCost();
            if (isUsageRecord(record) && cost != null && cost.signum() > 0) {
                total = total.add(cost);
            }
        }
        return total;
    }

    private boolean isUsageRecord(CostRecord record) {
        return record.getRecordType() != null
                && record.getRecordType().trim().equalsIgnoreCase("Usage");
    }

    private void validateDays(int days) {
        if (days != 7 && days != 30 && days != 90) {
            throw new IllegalArgumentException("Days must be 7, 30, or 90");
        }
    }

    private CostRecordResponse toResponse(CostRecord costRecord) {
        return new CostRecordResponse(
                costRecord.getId(),
                costRecord.getBillingDate(),
                costRecord.getServiceName(),
                costRecord.getRegion(),
                costRecord.getUsageType(),
                costRecord.getUsageQuantity(),
                costRecord.getUsageUnit(),
                costRecord.getUnblendedCost(),
                costRecord.getBlendedCost(),
                costRecord.getCurrency(),
                costRecord.getRecordType()
        );
    }
}
