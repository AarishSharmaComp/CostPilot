package com.costpilot.cost.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.service.AwsEc2ClientFactory;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.entity.CostRecord;
import com.costpilot.cost.repository.CostRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.costexplorer.CostExplorerClient;
import software.amazon.awssdk.services.costexplorer.model.CostExplorerException;
import software.amazon.awssdk.services.costexplorer.model.DateInterval;
import software.amazon.awssdk.services.costexplorer.model.Dimension;
import software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageRequest;
import software.amazon.awssdk.services.costexplorer.model.GetCostAndUsageResponse;
import software.amazon.awssdk.services.costexplorer.model.Group;
import software.amazon.awssdk.services.costexplorer.model.MetricValue;
import software.amazon.awssdk.services.costexplorer.model.ResultByTime;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CostRecordServiceTest {

    private static final UUID ACCOUNT_A_ID =
            UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ACCOUNT_B_ID =
            UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-11-28T12:00:00Z"),
            ZoneOffset.UTC
    );

    private AwsEc2ClientFactory clientFactory;
    private CostRecordRepository costRecordRepository;
    private AwsAccountRepository accountRepository;
    private CostExplorerClient costExplorerClient;
    private CostRecordService service;
    private AwsAccount accountA;
    private AwsAccount accountB;
    private final Map<UUID, ReentrantLock> simulatedAccountRowLocks = new ConcurrentHashMap<>();
    private final ThreadLocal<List<ReentrantLock>> transactionLocks =
            ThreadLocal.withInitial(ArrayList::new);

    @BeforeEach
    void setUp() {
        clientFactory = mock(AwsEc2ClientFactory.class);
        costRecordRepository = mock(CostRecordRepository.class);
        accountRepository = mock(AwsAccountRepository.class);
        costExplorerClient = mock(CostExplorerClient.class);
        service = new CostRecordService(
                clientFactory,
                costRecordRepository,
                accountRepository,
                FIXED_CLOCK
        );

        accountA = account(ACCOUNT_A_ID, "111111111111");
        accountB = account(ACCOUNT_B_ID, "222222222222");
        when(accountRepository.findByIdForUpdate(ACCOUNT_A_ID)).thenReturn(Optional.of(accountA));
        when(accountRepository.findByIdForUpdate(ACCOUNT_B_ID)).thenReturn(Optional.of(accountB));
        when(clientFactory.createCostExplorerClient(accountA)).thenReturn(costExplorerClient);
        when(clientFactory.createCostExplorerClient(accountB)).thenReturn(costExplorerClient);
        when(costRecordRepository.deleteSyncedCostRecordsForDate(any(), any())).thenReturn(0);
        when(costRecordRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void singlePageResponseIsValidatedThenReplacesExactFinalizedDatesForTheAccount() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-28", "Amazon EC2", "Usage", "10.25", "USD")), null));

        int savedCount = service.syncCosts(ACCOUNT_A_ID);

        assertEquals(1, savedCount);
        verify(clientFactory).createCostExplorerClient(accountA);
        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> requestCaptor =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient).getCostAndUsage(requestCaptor.capture());
        assertEquals("2026-06-01", requestCaptor.getValue().timePeriod().start());
        assertEquals("2026-11-29", requestCaptor.getValue().timePeriod().end());
        assertLinkedAccountFilter(requestCaptor.getValue(), "111111111111");
        verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(
                eq(ACCOUNT_B_ID), any()
        );
        verify(accountRepository).findByIdForUpdate(ACCOUNT_A_ID);
        verify(accountRepository, never()).findByIdForUpdate(ACCOUNT_B_ID);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Iterable<CostRecord>> recordsCaptor =
                (org.mockito.ArgumentCaptor<Iterable<CostRecord>>) (org.mockito.ArgumentCaptor<?>)
                        org.mockito.ArgumentCaptor.forClass(Iterable.class);
        verify(costRecordRepository).saveAll(recordsCaptor.capture());
        CostRecord saved = recordsCaptor.getValue().iterator().next();
        assertEquals(accountA, saved.getAwsAccount());
        assertEquals(LocalDate.parse("2026-11-28"), saved.getBillingDate());
        assertEquals(new BigDecimal("10.25"), saved.getUnblendedCost());
        assertEquals("USD", saved.getCurrency());
        assertNull(saved.getResource());

        org.mockito.InOrder order = inOrder(
                accountRepository,
                costExplorerClient,
                costRecordRepository
        );
        order.verify(accountRepository).findByIdForUpdate(ACCOUNT_A_ID);
        order.verify(costExplorerClient).getCostAndUsage(any(GetCostAndUsageRequest.class));
        order.verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-06-01")
        );
        order.verify(costRecordRepository).saveAll(any());
    }

    @Test
    void allPagesAreCombinedAndTheReturnedTokenIsSentOnTheNextRequest() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(page(dailyResults(
                        LocalDate.parse("2026-06-01"),
                        LocalDate.parse("2026-11-28"),
                        Map.of(LocalDate.parse("2026-11-27"), day("2026-11-27", "Amazon EC2", "Usage", "4.00", "USD"))
                ), " page\t2 "))
                .thenReturn(page(List.of(day("2026-11-28", "Amazon S3", "Usage", "2.00", "USD")), null));

        assertEquals(2, service.syncCosts(ACCOUNT_A_ID));

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> requests =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient, times(2)).getCostAndUsage(requests.capture());
        List<GetCostAndUsageRequest> captured = requests.getAllValues();
        assertNull(captured.get(0).nextPageToken());
        assertEquals(" page\t2 ", captured.get(1).nextPageToken());
        assertEquals(captured.get(0).timePeriod(), captured.get(1).timePeriod());
        assertEquals(captured.get(0).granularity(), captured.get(1).granularity());
        assertEquals(captured.get(0).metrics(), captured.get(1).metrics());
        assertEquals(captured.get(0).groupBy(), captured.get(1).groupBy());
        assertLinkedAccountFilter(captured.get(0), "111111111111");
        assertLinkedAccountFilter(captured.get(1), "111111111111");
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Iterable<CostRecord>> recordsCaptor =
                (org.mockito.ArgumentCaptor<Iterable<CostRecord>>) (org.mockito.ArgumentCaptor<?>)
                        org.mockito.ArgumentCaptor.forClass(Iterable.class);
        verify(costRecordRepository).saveAll(recordsCaptor.capture());
        List<CostRecord> combined = new ArrayList<>();
        recordsCaptor.getValue().forEach(combined::add);
        assertEquals(2, combined.size());
        assertTrue(combined.stream().anyMatch(record -> record.getServiceName().equals("Amazon EC2")));
        assertTrue(combined.stream().anyMatch(record -> record.getServiceName().equals("Amazon S3")));
    }

    @Test
    void managementAccountSyncFiltersToItsOwnAwsAccountAndKeepsRecordsOnThatAccount() {
        // A management role can see organization costs, so the request must
        // select only the management account ID represented by this entity.
        accountB.setRoleArn("arn:aws:iam::222222222222:role/CostPilotRole");
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day(
                        "2026-11-28", "Amazon EC2", "Usage", "7.50", "USD"
                )), null));

        assertEquals(1, service.syncCosts(ACCOUNT_B_ID));

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> requestCaptor =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient).getCostAndUsage(requestCaptor.capture());
        assertLinkedAccountFilter(requestCaptor.getValue(), "222222222222");

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Iterable<CostRecord>> recordsCaptor =
                (org.mockito.ArgumentCaptor<Iterable<CostRecord>>) (org.mockito.ArgumentCaptor<?>)
                        org.mockito.ArgumentCaptor.forClass(Iterable.class);
        verify(costRecordRepository).saveAll(recordsCaptor.capture());
        CostRecord saved = recordsCaptor.getValue().iterator().next();
        assertEquals(accountB, saved.getAwsAccount());
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(
                eq(ACCOUNT_A_ID), any()
        );
    }

    @Test
    void distinctGroupsForTheSameDailyPeriodCanBeCombinedAcrossPages() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(
                        day("2026-11-28", "Amazon EC2", "Usage", "4.00", "USD")
                ), "groups-next"))
                .thenReturn(page(List.of(
                        day("2026-11-28", "Amazon S3", "Usage", "2.00", "USD")
                ), null));

        assertEquals(2, service.syncCosts(ACCOUNT_A_ID));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Iterable<CostRecord>> recordsCaptor =
                (org.mockito.ArgumentCaptor<Iterable<CostRecord>>) (org.mockito.ArgumentCaptor<?>)
                        org.mockito.ArgumentCaptor.forClass(Iterable.class);
        verify(costRecordRepository).saveAll(recordsCaptor.capture());
        List<CostRecord> combined = new ArrayList<>();
        recordsCaptor.getValue().forEach(combined::add);
        assertEquals(2, combined.size());
        assertTrue(combined.stream().anyMatch(record -> record.getBillingDate()
                .equals(LocalDate.parse("2026-11-28"))
                && record.getServiceName().equals("Amazon EC2")));
        assertTrue(combined.stream().anyMatch(record -> record.getBillingDate()
                .equals(LocalDate.parse("2026-11-28"))
                && record.getServiceName().equals("Amazon S3")));
    }

    @Test
    void sameAccountSyncsSerializeBeforeAwsRetrievalAndReleaseAfterSuccess() throws Exception {
        CountDownLatch firstAwsCallEntered = new CountDownLatch(1);
        CountDownLatch allowFirstAwsCallToFinish = new CountDownLatch(1);
        CountDownLatch secondLockAttempted = new CountDownLatch(1);
        CountDownLatch secondAwsCallEntered = new CountDownLatch(1);
        AtomicInteger lockAttempts = new AtomicInteger();
        AtomicInteger awsCalls = new AtomicInteger();
        AtomicReference<Thread> secondLockThread = new AtomicReference<>();
        installSimulatedDatabaseRowLock(() -> {
            if (lockAttempts.incrementAndGet() == 2) {
                secondLockThread.set(Thread.currentThread());
                secondLockAttempted.countDown();
            }
        });
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenAnswer(invocation -> {
                    if (awsCalls.incrementAndGet() == 1) {
                        firstAwsCallEntered.countDown();
                        awaitLatchInMock(allowFirstAwsCallToFinish);
                    } else {
                        secondAwsCallEntered.countDown();
                    }
                    return completePage(List.of(
                            day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")
                    ), null);
                });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = executor.submit(
                    () -> syncWithSimulatedTransaction(ACCOUNT_A_ID)
            );
            assertTrue(firstAwsCallEntered.await(3, TimeUnit.SECONDS));
            Future<Integer> second = executor.submit(
                    () -> syncWithSimulatedTransaction(ACCOUNT_A_ID)
            );
            assertTrue(secondLockAttempted.await(3, TimeUnit.SECONDS));
            assertTrue(awaitLockQueue(
                    simulatedAccountRowLocks.get(ACCOUNT_A_ID),
                    secondLockThread.get()
            ));
            assertFalse(secondAwsCallEntered.await(200, TimeUnit.MILLISECONDS));

            allowFirstAwsCallToFinish.countDown();
            assertTrue(secondAwsCallEntered.await(3, TimeUnit.SECONDS));
            assertEquals(1, first.get(3, TimeUnit.SECONDS));
            assertEquals(1, second.get(3, TimeUnit.SECONDS));
            assertFalse(simulatedAccountRowLocks.get(ACCOUNT_A_ID).isLocked());
        } finally {
            allowFirstAwsCallToFinish.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void differentAccountSyncsCanRetrieveAwsDataAtTheSameTime() throws Exception {
        CountDownLatch bothAwsCallsEntered = new CountDownLatch(2);
        CountDownLatch allowAwsCallsToFinish = new CountDownLatch(1);
        installSimulatedDatabaseRowLock(null);
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenAnswer(invocation -> {
                    bothAwsCallsEntered.countDown();
                    awaitLatchInMock(allowAwsCallsToFinish);
                    return completePage(List.of(
                            day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")
                    ), null);
                });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> accountA = executor.submit(
                    () -> syncWithSimulatedTransaction(ACCOUNT_A_ID)
            );
            Future<Integer> accountB = executor.submit(
                    () -> syncWithSimulatedTransaction(ACCOUNT_B_ID)
            );
            assertTrue(bothAwsCallsEntered.await(3, TimeUnit.SECONDS));
            allowAwsCallsToFinish.countDown();
            assertEquals(1, accountA.get(3, TimeUnit.SECONDS));
            assertEquals(1, accountB.get(3, TimeUnit.SECONDS));
            assertFalse(simulatedAccountRowLocks.get(ACCOUNT_A_ID).isLocked());
            assertFalse(simulatedAccountRowLocks.get(ACCOUNT_B_ID).isLocked());
        } finally {
            allowAwsCallsToFinish.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void simulatedAccountLockIsReleasedAfterAwsFailure() {
        installSimulatedDatabaseRowLock(null);
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenThrow(accessDenied())
                .thenReturn(completePage(List.of(
                        day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")
                ), null));

        assertThrows(ResponseStatusException.class,
                () -> syncWithSimulatedTransaction(ACCOUNT_A_ID));
        assertFalse(simulatedAccountRowLocks.get(ACCOUNT_A_ID).isLocked());
        assertEquals(1, syncWithSimulatedTransaction(ACCOUNT_A_ID));
    }

    @Test
    void simulatedAccountLockIsReleasedAfterValidationFailure() {
        installSimulatedDatabaseRowLock(null);
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(page(List.of(day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")), null))
                .thenReturn(completePage(List.of(
                        day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")
                ), null));

        assertThrows(ResponseStatusException.class,
                () -> syncWithSimulatedTransaction(ACCOUNT_A_ID));
        assertFalse(simulatedAccountRowLocks.get(ACCOUNT_A_ID).isLocked());
        assertEquals(1, syncWithSimulatedTransaction(ACCOUNT_A_ID));
    }

    @Test
    void simulatedAccountLockIsReleasedAfterPersistenceFailure() {
        installSimulatedDatabaseRowLock(null);
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(
                        day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")
                ), null));
        when(costRecordRepository.saveAll(any()))
                .thenThrow(new DataIntegrityViolationException("simulated write failure"))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertThrows(ResponseStatusException.class,
                () -> syncWithSimulatedTransaction(ACCOUNT_A_ID));
        assertFalse(simulatedAccountRowLocks.get(ACCOUNT_A_ID).isLocked());
        assertEquals(1, syncWithSimulatedTransaction(ACCOUNT_A_ID));
    }

    @Test
    void repeatedPaginationTokenFailsWithoutReplacingExistingData() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(page(List.of(day("2026-11-27", "Amazon EC2", "Usage", "4", "USD")), "repeat"))
                .thenReturn(page(List.of(day("2026-11-28", "Amazon S3", "Usage", "2", "USD")), "repeat"));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
        assertTrue(error.getReason().contains("repeated pagination token"));
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void emptyPaginationTokenIsForwardedInsteadOfTreatedAsTerminal() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-28", "Amazon EC2", "Usage", "1", "USD")), ""))
                .thenReturn(page(List.of(), null));

        assertEquals(1, service.syncCosts(ACCOUNT_A_ID));

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> requests =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient, times(2)).getCostAndUsage(requests.capture());
        assertEquals("", requests.getAllValues().get(1).nextPageToken());
    }

    @Test
    void firstPageAwsFailurePreservesExistingDataAndReturnsSafeError() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenThrow(accessDenied());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
        assertTrue(error.getReason().contains("AWS denied Cost Explorer access"));
        assertFalse(error.getReason().contains("secret"));
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void laterPageAwsFailurePreservesExistingData() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(page(List.of(day("2026-11-27", "Amazon EC2", "Usage", "4", "USD")), "page-2"))
                .thenThrow(accessDenied());

        assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        verify(costExplorerClient, times(2)).getCostAndUsage(any(GetCostAndUsageRequest.class));
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void inconsistentCurrencyFailsValidationBeforeReplacement() {
        ResultByTime mixedCurrencyDay = ResultByTime.builder()
                .timePeriod(DateInterval.builder().start("2026-11-28").end("2026-11-29").build())
                .groups(
                        group("Amazon EC2", "Usage", "1.00", "USD"),
                        group("Amazon S3", "Usage", "1.00", "EUR")
                )
                .build();
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(mixedCurrencyDay), null));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
        assertTrue(error.getReason().contains("inconsistent currencies"));
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void outOfRangeBillingDateFailsValidationBeforeReplacement() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-29", "Amazon EC2", "Usage", "1", "USD")), null));

        assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
    }

    @Test
    void duplicateAwsRowsFailValidationBeforeReplacement() {
        ResultByTime duplicateRows = ResultByTime.builder()
                .timePeriod(DateInterval.builder().start("2026-11-28").end("2026-11-29").build())
                .groups(
                        group("Amazon EC2", "Usage", "1.00", "USD"),
                        group("Amazon EC2", "Usage", "1.00", "USD")
                )
                .build();
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(duplicateRows), null));

        assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void missingDailyPeriodFailsBeforeAnyReplacement() {
        List<ResultByTime> results = dailyResults(
                LocalDate.parse("2026-06-01"),
                LocalDate.parse("2026-11-29"),
                Map.of()
        );
        results.removeIf(result -> result.timePeriod().start().equals("2026-10-12"));
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(page(results, null));

        assertThrows(ResponseStatusException.class, () -> service.syncCosts(ACCOUNT_A_ID));

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void completelyEmptySuccessfulResponseFailsSafelyWithoutReplacingStoredData() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(page(List.of(), null));

        assertThrows(ResponseStatusException.class, () -> service.syncCosts(ACCOUNT_A_ID));

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void aDailyPeriodWithNoGroupsIsAValidZeroCostDayAndIsReplaced() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(emptyDay("2026-11-28", false)), null));

        assertEquals(0, service.syncCosts(ACCOUNT_A_ID));

        verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void estimatedDateIsNeitherDeletedNorPersistedWhenNoPriorDataExists() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(
                        day("2026-11-28", "Amazon EC2", "Usage", "9.99", "USD", true)
                ), null));

        assertEquals(0, service.syncCosts(ACCOUNT_A_ID));

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
        verify(costRecordRepository, never()).saveAll(any());
    }

    @Test
    void mixedEstimatedAndFinalizedDaysReplaceOnlyFinalizedDayAndPreserveExistingEstimatedRow() {
        CostRecord previouslyStoredEstimatedRow = new CostRecord();
        previouslyStoredEstimatedRow.setAwsAccount(accountA);
        previouslyStoredEstimatedRow.setBillingDate(LocalDate.parse("2026-11-27"));
        previouslyStoredEstimatedRow.setServiceName("Previously trusted service");
        previouslyStoredEstimatedRow.setResource(null);
        CostRecord previouslyStoredFinalizedRow = new CostRecord();
        previouslyStoredFinalizedRow.setAwsAccount(accountA);
        previouslyStoredFinalizedRow.setBillingDate(LocalDate.parse("2026-11-28"));
        previouslyStoredFinalizedRow.setServiceName("Old finalized service");
        previouslyStoredFinalizedRow.setResource(null);
        List<CostRecord> storedRows = new ArrayList<>(List.of(
                previouslyStoredEstimatedRow,
                previouslyStoredFinalizedRow
        ));
        when(costRecordRepository.deleteSyncedCostRecordsForDate(any(), any()))
                .thenAnswer(invocation -> {
                    UUID accountId = invocation.getArgument(0);
                    LocalDate billingDate = invocation.getArgument(1);
                    int before = storedRows.size();
                    storedRows.removeIf(record -> record.getAwsAccount().getId().equals(accountId)
                            && record.getResource() == null
                            && record.getBillingDate().equals(billingDate));
                    return before - storedRows.size();
                });
        when(costRecordRepository.saveAll(any())).thenAnswer(invocation -> {
            Iterable<CostRecord> records = invocation.getArgument(0);
            records.forEach(storedRows::add);
            return records;
        });
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(
                        day("2026-11-27", "Amazon EC2", "Usage", "99.00", "USD", true),
                        day("2026-11-28", "Amazon S3", "Usage", "2.00", "USD", false)
                ), null));

        assertEquals(1, service.syncCosts(ACCOUNT_A_ID));

        assertTrue(storedRows.contains(previouslyStoredEstimatedRow));
        assertFalse(storedRows.contains(previouslyStoredFinalizedRow));
        assertTrue(storedRows.stream().anyMatch(record -> record.getBillingDate()
                .equals(LocalDate.parse("2026-11-28"))
                && "Amazon S3".equals(record.getServiceName())));
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-27")
        );
    }

    @Test
    void duplicateDailyPeriodRowsAreRejectedBeforeReplacement() {
        ResultByTime duplicate = day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD");
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(duplicate, duplicate), null));

        assertThrows(ResponseStatusException.class, () -> service.syncCosts(ACCOUNT_A_ID));

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
    }

    @Test
    void nonDailyPeriodBoundariesAreRejected() {
        ResultByTime twoDayPeriod = ResultByTime.builder()
                .timePeriod(DateInterval.builder().start("2026-11-27").end("2026-11-29").build())
                .groups(group("Amazon EC2", "Usage", "1.00", "USD"))
                .build();
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(twoDayPeriod), null));

        assertThrows(ResponseStatusException.class, () -> service.syncCosts(ACCOUNT_A_ID));

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
    }

    @Test
    void accountScopedDeletesLeaveOtherAccountsAndResourceLinkedRecordsAlone() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-28", "Amazon EC2", "Usage", "1", "USD")), null));

        service.syncCosts(ACCOUNT_A_ID);

        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(
                eq(ACCOUNT_B_ID), any()
        );
        verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
    }

    @Test
    void requestUsesInclusiveStartAndExclusiveTomorrowAndIncludesCurrentDate() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-28", "Amazon EC2", "Usage", "1", "USD")), null));

        service.syncCosts(ACCOUNT_A_ID);

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> request =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient).getCostAndUsage(request.capture());
        assertEquals("2026-06-01", request.getValue().timePeriod().start());
        assertEquals("2026-11-29", request.getValue().timePeriod().end());
        verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-29")
        );
    }

    @Test
    void leapDayIsAValidDailyPeriodAndMonthYearBoundariesUseCalendarDates() {
        Clock leapClock = Clock.fixed(Instant.parse("2024-03-01T12:00:00Z"), ZoneOffset.UTC);
        CostRecordService leapService = new CostRecordService(
                clientFactory, costRecordRepository, accountRepository, leapClock
        );
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenAnswer(invocation -> {
                    GetCostAndUsageRequest request = invocation.getArgument(0);
                    LocalDate start = LocalDate.parse(request.timePeriod().start());
                    LocalDate end = LocalDate.parse(request.timePeriod().end());
                    return page(dailyResults(start, end, Map.of(
                            LocalDate.parse("2024-02-29"),
                            day("2024-02-29", "Amazon EC2", "Usage", "1", "USD")
                    )), null);
                });

        leapService.syncCosts(ACCOUNT_A_ID);

        org.mockito.ArgumentCaptor<GetCostAndUsageRequest> request =
                org.mockito.ArgumentCaptor.forClass(GetCostAndUsageRequest.class);
        verify(costExplorerClient).getCostAndUsage(request.capture());
        assertEquals("2023-10-01", request.getValue().timePeriod().start());
        assertEquals("2024-03-02", request.getValue().timePeriod().end());
        verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2024-02-29")
        );
    }

    @Test
    void databaseWriteFailureReturnsSafeErrorAndIsCoveredByTransactionalBoundary() {
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-28", "Amazon EC2", "Usage", "1.00", "USD")), null));
        when(costRecordRepository.saveAll(any()))
                .thenThrow(new DataIntegrityViolationException("internal database detail"));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(ACCOUNT_A_ID)
        );

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatusCode());
        assertTrue(error.getReason().contains("transaction was rolled back"));
        assertFalse(error.getReason().contains("internal database detail"));
        verify(costRecordRepository).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
    }

    @Test
    void retryingSuccessfulSyncReplacesTheSameRowsInsteadOfDuplicatingThem() {
        List<CostRecord> storedRows = new ArrayList<>();
        CostRecord accountBStoredRow = new CostRecord();
        accountBStoredRow.setAwsAccount(accountB);
        accountBStoredRow.setBillingDate(LocalDate.parse("2026-11-28"));
        accountBStoredRow.setResource(null);
        storedRows.add(accountBStoredRow);
        when(costRecordRepository.deleteSyncedCostRecordsForDate(any(), any())).thenAnswer(invocation -> {
            UUID accountId = invocation.getArgument(0);
            LocalDate billingDate = invocation.getArgument(1);
            int before = storedRows.size();
            storedRows.removeIf(record -> record.getAwsAccount().getId().equals(accountId)
                    && record.getResource() == null
                    && record.getBillingDate().equals(billingDate));
            return before - storedRows.size();
        });
        when(costRecordRepository.saveAll(any())).thenAnswer(invocation -> {
            Iterable<CostRecord> records = invocation.getArgument(0);
            records.forEach(storedRows::add);
            return records;
        });
        when(costExplorerClient.getCostAndUsage(any(GetCostAndUsageRequest.class)))
                .thenReturn(completePage(List.of(day("2026-11-28", "Amazon EC2", "Usage", "10.25", "USD")), null));

        assertEquals(1, service.syncCosts(ACCOUNT_A_ID));
        assertEquals(1, service.syncCosts(ACCOUNT_A_ID));

        assertEquals(2, storedRows.size());
        assertTrue(storedRows.stream().anyMatch(record -> record.getAwsAccount().getId()
                .equals(ACCOUNT_A_ID)));
        assertTrue(storedRows.stream().anyMatch(record -> record.getAwsAccount().getId()
                .equals(ACCOUNT_B_ID)));
        verify(costRecordRepository, times(2)).deleteSyncedCostRecordsForDate(
                ACCOUNT_A_ID, LocalDate.parse("2026-11-28")
        );
    }

    @Test
    void unknownAccountFailsBeforeAwsOrPersistence() {
        UUID unknownId = UUID.randomUUID();
        when(accountRepository.findByIdForUpdate(unknownId)).thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.syncCosts(unknownId)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(clientFactory, never()).createCostExplorerClient(any(AwsAccount.class));
        verify(costRecordRepository, never()).deleteSyncedCostRecordsForDate(any(), any());
    }

    @Test
    void persistenceMethodIsTransactionalForAtomicReplacement() throws Exception {
        Transactional transactional = CostRecordService.class
                .getMethod("syncCosts", UUID.class)
                .getAnnotation(Transactional.class);

        assertTrue(transactional != null);
    }

    private void installSimulatedDatabaseRowLock(Runnable onLookup) {
        doAnswer(invocation -> {
            UUID accountId = invocation.getArgument(0);
            if (onLookup != null) {
                onLookup.run();
            }
            ReentrantLock rowLock = simulatedAccountRowLocks.computeIfAbsent(
                    accountId,
                    ignored -> new ReentrantLock()
            );
            rowLock.lock();
            transactionLocks.get().add(rowLock);
            return Optional.ofNullable(accountId.equals(ACCOUNT_A_ID) ? accountA
                    : accountId.equals(ACCOUNT_B_ID) ? accountB : null);
        }).when(accountRepository).findByIdForUpdate(any());
    }

    private int syncWithSimulatedTransaction(UUID accountId) {
        try {
            return service.syncCosts(accountId);
        } finally {
            List<ReentrantLock> locks = transactionLocks.get();
            for (int index = locks.size() - 1; index >= 0; index--) {
                locks.get(index).unlock();
            }
            transactionLocks.remove();
        }
    }

    private void awaitLatchInMock(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting in synchronization test");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Synchronization test was interrupted", exception);
        }
    }

    private boolean awaitLockQueue(ReentrantLock rowLock, Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            if (thread != null && rowLock.hasQueuedThread(thread)) {
                return true;
            }
            Thread.yield();
        }
        return false;
    }

    private AwsAccount account(UUID id, String awsAccountId) {
        AwsAccount account = new AwsAccount();
        account.setId(id);
        account.setAccountId(awsAccountId);
        return account;
    }

    private void assertLinkedAccountFilter(
            GetCostAndUsageRequest request,
            String expectedAwsAccountId
    ) {
        assertEquals(Dimension.LINKED_ACCOUNT, request.filter().dimensions().key());
        assertEquals(List.of(expectedAwsAccountId), request.filter().dimensions().values());
    }

    private GetCostAndUsageResponse page(List<ResultByTime> results, String nextToken) {
        return GetCostAndUsageResponse.builder()
                .resultsByTime(results)
                .nextPageToken(nextToken)
                .build();
    }

    private GetCostAndUsageResponse completePage(
            List<ResultByTime> overrides,
            String nextToken
    ) {
        Set<LocalDate> overriddenDates = new HashSet<>();
        for (ResultByTime result : overrides) {
            overriddenDates.add(LocalDate.parse(result.timePeriod().start()));
        }
        List<ResultByTime> results = new ArrayList<>();
        for (LocalDate date = LocalDate.parse("2026-06-01");
             date.isBefore(LocalDate.parse("2026-11-29"));
             date = date.plusDays(1)) {
            if (!overriddenDates.contains(date)) {
                results.add(emptyDay(date.toString(), false));
            }
        }
        results.addAll(overrides);
        return page(results, nextToken);
    }

    private List<ResultByTime> dailyResults(
            LocalDate startDate,
            LocalDate endDateExclusive,
            Map<LocalDate, ResultByTime> overrides
    ) {
        List<ResultByTime> results = new ArrayList<>();
        for (LocalDate date = startDate; date.isBefore(endDateExclusive); date = date.plusDays(1)) {
            results.add(overrides.getOrDefault(date, emptyDay(date.toString(), false)));
        }
        return results;
    }

    private ResultByTime day(
            String start,
            String serviceName,
            String recordType,
            String amount,
            String currency
    ) {
        return day(start, serviceName, recordType, amount, currency, false);
    }

    private ResultByTime day(
            String start,
            String serviceName,
            String recordType,
            String amount,
            String currency,
            boolean estimated
    ) {
        LocalDate date = LocalDate.parse(start);
        return ResultByTime.builder()
                .timePeriod(DateInterval.builder()
                        .start(date.toString())
                        .end(date.plusDays(1).toString())
                        .build())
                .groups(group(serviceName, recordType, amount, currency))
                .estimated(estimated)
                .build();
    }

    private ResultByTime emptyDay(String start, boolean estimated) {
        LocalDate date = LocalDate.parse(start);
        return ResultByTime.builder()
                .timePeriod(DateInterval.builder()
                        .start(date.toString())
                        .end(date.plusDays(1).toString())
                        .build())
                .groups(List.of())
                .estimated(estimated)
                .build();
    }

    private Group group(String serviceName, String recordType, String amount, String currency) {
        return Group.builder()
                .keys(serviceName, recordType)
                .metrics(Map.of("UnblendedCost", MetricValue.builder()
                        .amount(amount)
                        .unit(currency)
                        .build()))
                .build();
    }

    private CostExplorerException accessDenied() {
        return (CostExplorerException) CostExplorerException.builder()
                .message("AccessDenied; never expose service credentials")
                .statusCode(403)
                .build();
    }
}
