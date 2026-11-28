package com.costpilot.cost.service;

import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.dto.CostAmountResponse;
import com.costpilot.cost.dto.CostSummaryResponse;
import com.costpilot.cost.entity.CostRecord;
import com.costpilot.cost.repository.CostRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CostQueryServiceTest {

    private CostRecordRepository costRecordRepository;
    private AwsAccountRepository awsAccountRepository;
    private CostQueryService service;
    private UUID accountA;
    private UUID accountB;

    @BeforeEach
    void setUp() {
        costRecordRepository = mock(CostRecordRepository.class);
        awsAccountRepository = mock(AwsAccountRepository.class);
        service = new CostQueryService(costRecordRepository, awsAccountRepository);
        accountA = UUID.randomUUID();
        accountB = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountA)).thenReturn(true);
        when(awsAccountRepository.existsById(accountB)).thenReturn(true);
    }

    @Test
    void accountSummaryReadsOnlyTheRequestedAccountsRows() {
        when(costRecordRepository.findByAwsAccount_Id(accountA))
                .thenReturn(List.of(record("12.50", "USD", "Usage")));
        when(costRecordRepository.findByAwsAccount_Id(accountB))
                .thenReturn(List.of(record("30.00", "EUR", "Usage")));

        CostSummaryResponse a = service.getCostSummary(accountA);
        CostSummaryResponse b = service.getCostSummary(accountB);

        assertEquals(new BigDecimal("12.50"), a.getGrossUsage());
        assertEquals("USD", a.getCurrency());
        assertEquals(new BigDecimal("30.00"), b.getGrossUsage());
        assertEquals("EUR", b.getCurrency());
        verify(costRecordRepository).findByAwsAccount_Id(accountA);
        verify(costRecordRepository).findByAwsAccount_Id(accountB);
        verify(costRecordRepository, never()).findAll();
    }

    @Test
    void usageQueriesIncludeAccountIdInTheRepositoryMethod() {
        LocalDate today = LocalDate.now();
        when(costRecordRepository.findByAwsAccount_IdAndBillingDateBetween(
                eq(accountA), any(LocalDate.class), eq(today)))
                .thenReturn(List.of(record("8.25", "USD", "Usage")));

        CostAmountResponse usage = service.getMonthlyGrossUsage(accountA);

        assertEquals(new BigDecimal("8.25"), usage.amount());
        assertEquals("USD", usage.currency());
        verify(costRecordRepository).findByAwsAccount_IdAndBillingDateBetween(
                eq(accountA), any(LocalDate.class), eq(today));
        verify(costRecordRepository, never()).findAll();
    }

    @Test
    void invalidAccountReturnsNotFoundWithoutQueryingCosts() {
        UUID missingAccount = UUID.randomUUID();

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCostSummary(missingAccount)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(costRecordRepository, never()).findByAwsAccount_Id(any());
    }

    @Test
    void mixedCurrenciesAreRejectedInsteadOfSummed() {
        when(costRecordRepository.findByAwsAccount_Id(accountA)).thenReturn(List.of(
                record("10.00", "USD", "Usage"),
                record("8.00", "EUR", "Usage")
        ));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCostSummary(accountA)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(costRecordRepository).findByAwsAccount_Id(accountA);
    }

    @Test
    void amountsWithoutCurrencyAreRejected() {
        when(costRecordRepository.findByAwsAccount_Id(accountA))
                .thenReturn(List.of(record("10.00", null, "Usage")));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCostSummary(accountA)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    private CostRecord record(String amount, String currency, String recordType) {
        CostRecord record = new CostRecord();
        record.setBillingDate(LocalDate.now());
        record.setUnblendedCost(new BigDecimal(amount));
        record.setCurrency(currency);
        record.setRecordType(recordType);
        record.setServiceName("Amazon EC2");
        return record;
    }
}
