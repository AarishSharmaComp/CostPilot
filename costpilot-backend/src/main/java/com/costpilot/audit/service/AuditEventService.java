package com.costpilot.audit.service;

import com.costpilot.audit.dto.AuditEventResponse;
import com.costpilot.audit.entity.AuditEvent;
import com.costpilot.audit.repository.AuditEventRepository;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class AuditEventService {

    private static final int MAX_PAGE_SIZE = 500;

    private final AuditEventRepository repository;

    public AuditEventService(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void record(
            String actor,
            String action,
            String result,
            String summary,
            AwsAccount account,
            AwsResource resource,
            UUID recommendationId,
            UUID resizeActionId
    ) {
        AuditEvent event = new AuditEvent();
        AwsAccount eventAccount = account;
        if (eventAccount == null && resource != null) {
            eventAccount = resource.getAwsAccount();
        }
        event.setAccountId(eventAccount == null ? null : eventAccount.getId());
        event.setAccountName(eventAccount == null ? null : eventAccount.getName());
        event.setActor(limit(actor == null || actor.isBlank() ? "CostPilot system" : actor, 255));
        event.setAction(limit(action, 64));
        event.setResult(limit(result, 32));
        event.setSummary(limit(summary, 4000));
        if (resource != null) {
            event.setResourceId(limit(resource.getResourceId(), 255));
            event.setResourceName(limit(
                    resource.getResourceName() == null || resource.getResourceName().isBlank()
                            ? resource.getResourceId()
                            : resource.getResourceName(),
                    255
            ));
            event.setRegionCode(resource.getRegion() == null
                    ? null
                    : limit(resource.getRegion().getCode(), 64));
        }
        event.setRecommendationId(recommendationId);
        event.setResizeActionId(resizeActionId);
        event.setOccurredAt(Instant.now());
        repository.save(event);
    }

    @Transactional(readOnly = true)
    public List<AuditEventResponse> getRecentEvents(UUID accountId, int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, MAX_PAGE_SIZE));
        PageRequest page = PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "occurredAt"));
        List<AuditEvent> events = accountId == null
                ? repository.findAllByOrderByOccurredAtDesc(page)
                : repository.findByAccountIdOrderByOccurredAtDesc(accountId, page);
        return events.stream().map(this::toResponse).toList();
    }

    private AuditEventResponse toResponse(AuditEvent event) {
        return new AuditEventResponse(
                event.getId(),
                event.getAccountId(),
                event.getAccountName(),
                event.getActor(),
                event.getAction(),
                event.getResult(),
                event.getSummary(),
                event.getResourceId(),
                event.getResourceName(),
                event.getRegionCode(),
                event.getRecommendationId(),
                event.getResizeActionId(),
                event.getOccurredAt()
        );
    }

    private static String limit(String value, int maxLength) {
        if (value == null) return null;
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
