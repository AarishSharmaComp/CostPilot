package com.costpilot.audit.controller;

import com.costpilot.audit.dto.AuditEventResponse;
import com.costpilot.audit.service.AuditEventService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/audit-events")
public class AuditEventController {

    private final AuditEventService service;

    public AuditEventController(AuditEventService service) {
        this.service = service;
    }

    @GetMapping
    public List<AuditEventResponse> getRecentEvents(
            @RequestParam(required = false) UUID accountId,
            @RequestParam(defaultValue = "200") int limit
    ) {
        return service.getRecentEvents(accountId, limit);
    }
}
