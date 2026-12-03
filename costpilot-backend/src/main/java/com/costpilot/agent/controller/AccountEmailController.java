package com.costpilot.agent.controller;

import com.costpilot.agent.dto.AccountEmailRequest;
import com.costpilot.agent.dto.AccountEmailResponse;
import com.costpilot.agent.service.AccountEmailService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/agent/email")
public class AccountEmailController {

    private final AccountEmailService accountEmailService;

    public AccountEmailController(AccountEmailService accountEmailService) {
        this.accountEmailService = accountEmailService;
    }

    @PostMapping("/account/{accountId}")
    public AccountEmailResponse sendAccountEmail(
            @PathVariable UUID accountId,
            @Valid @RequestBody AccountEmailRequest request
    ) {
        return accountEmailService.sendAccountEmail(accountId, request);
    }
}
