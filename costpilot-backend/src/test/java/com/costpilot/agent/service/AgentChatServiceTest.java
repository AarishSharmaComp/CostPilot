package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentBillingRecord;
import com.costpilot.agent.dto.AgentChatRequest;
import com.costpilot.agent.dto.AgentServiceChatRequest;
import com.costpilot.agent.dto.AgentServiceChatResponse;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.dto.CostRecordResponse;
import com.costpilot.cost.service.CostQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentChatServiceTest {

    private AwsAccountRepository awsAccountRepository;
    private CostQueryService costQueryService;
    private AgentServiceClient agentServiceClient;
    private AgentChatService agentChatService;

    @BeforeEach
    void setUp() {
        awsAccountRepository = mock(AwsAccountRepository.class);
        costQueryService = mock(CostQueryService.class);
        agentServiceClient = mock(AgentServiceClient.class);
        agentChatService = new AgentChatService(
                awsAccountRepository,
                costQueryService,
                agentServiceClient
        );
    }

    @Test
    void sendsOnlyTheSelectedAccountsBillingContextToAgent() {
        UUID accountId = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountId)).thenReturn(true);
        when(costQueryService.getCostsByAccount(accountId)).thenReturn(List.of(
                new CostRecordResponse(
                        4L,
                        LocalDate.parse("2026-11-01"),
                        "Amazon EC2",
                        "us-east-1",
                        "BoxUsage",
                        BigDecimal.ONE,
                        "Hrs",
                        new BigDecimal("12.50"),
                        new BigDecimal("12.50"),
                        "USD",
                        "Usage"
                )
        ));
        when(agentServiceClient.chat(any(AgentServiceChatRequest.class)))
                .thenReturn(new AgentServiceChatResponse("Selected account total: $12.50"));

        var response = agentChatService.chat(new AgentChatRequest(
                "  Summarize costs  ", accountId
        ));

        assertEquals("Selected account total: $12.50", response.response());
        var order = inOrder(awsAccountRepository, agentServiceClient, costQueryService);
        order.verify(awsAccountRepository).existsById(accountId);
        order.verify(agentServiceClient).ensureConfigured();
        order.verify(costQueryService).getCostsByAccount(accountId);
        order.verify(agentServiceClient).chat(new AgentServiceChatRequest(
                "Summarize costs",
                List.of(new AgentBillingRecord(
                        LocalDate.parse("2026-11-01"),
                        "Amazon EC2",
                        new BigDecimal("12.50"),
                        "USD",
                        "Usage"
                ))
        ));
    }

    @Test
    void missingAccountDoesNotRetrieveOrSendBillingData() {
        UUID accountId = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountId)).thenReturn(false);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> agentChatService.chat(new AgentChatRequest("Summarize costs", accountId))
        );

        assertEquals(404, exception.getStatusCode().value());
        verify(costQueryService, never()).getCostsByAccount(any());
        verify(agentServiceClient, never()).chat(any());
    }

    @Test
    void missingAgentConfigurationStopsBeforeCostLookup() {
        UUID accountId = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountId)).thenReturn(true);
        doThrow(new AgentServiceUnavailableException())
                .when(agentServiceClient).ensureConfigured();

        assertThrows(
                AgentServiceUnavailableException.class,
                () -> agentChatService.chat(new AgentChatRequest("Summarize costs", accountId))
        );

        verify(costQueryService, never()).getCostsByAccount(any());
        verify(agentServiceClient, never()).chat(any());
    }

    @Test
    void upstreamAgentFailurePropagatesAfterScopedCostRetrieval() {
        UUID accountId = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountId)).thenReturn(true);
        when(costQueryService.getCostsByAccount(accountId)).thenReturn(List.of());
        doThrow(new AgentServiceUnavailableException())
                .when(agentServiceClient).chat(any(AgentServiceChatRequest.class));

        assertThrows(
                AgentServiceUnavailableException.class,
                () -> agentChatService.chat(new AgentChatRequest("Summarize costs", accountId))
        );

        var order = inOrder(awsAccountRepository, agentServiceClient, costQueryService);
        order.verify(awsAccountRepository).existsById(accountId);
        order.verify(agentServiceClient).ensureConfigured();
        order.verify(costQueryService).getCostsByAccount(accountId);
        order.verify(agentServiceClient).chat(any(AgentServiceChatRequest.class));
    }
}
