package com.costpilot.audit.service;

import com.costpilot.audit.entity.AuditEvent;
import com.costpilot.audit.repository.AuditEventRepository;
import com.costpilot.aws.entity.AwsAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditEventServiceTest {

    private AuditEventRepository repository;
    private AuditEventService service;

    @BeforeEach
    void setUp() {
        repository = mock(AuditEventRepository.class);
        service = new AuditEventService(repository);
    }

    @Test
    void recordStoresActorAccountActionAndSummary() {
        UUID accountId = UUID.randomUUID();
        AwsAccount account = new AwsAccount();
        account.setId(accountId);
        account.setName("development");

        service.record("admin@example.com", "AWS_SYNC_COMPLETED", "SUCCESS",
                "Sync completed.", account, null, null, null);

        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(repository).save(event.capture());
        assertEquals(accountId, event.getValue().getAccountId());
        assertEquals("development", event.getValue().getAccountName());
        assertEquals("admin@example.com", event.getValue().getActor());
        assertEquals("AWS_SYNC_COMPLETED", event.getValue().getAction());
        assertEquals("SUCCESS", event.getValue().getResult());
        assertEquals("Sync completed.", event.getValue().getSummary());
    }

    @Test
    void recentEventsAreAccountScopedAndLimitIsCapped() {
        UUID accountId = UUID.randomUUID();
        when(repository.findByAccountIdOrderByOccurredAtDesc(eq(accountId), any(Pageable.class)))
                .thenReturn(List.of());

        service.getRecentEvents(accountId, 9000);

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByAccountIdOrderByOccurredAtDesc(eq(accountId), page.capture());
        assertEquals(500, page.getValue().getPageSize());
        assertEquals("occurredAt: DESC", page.getValue().getSort().toString());
    }
}
