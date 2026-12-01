package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentAnalyzeRequest;
import com.costpilot.agent.dto.AgentBillingRecord;
import com.costpilot.agent.dto.AgentServiceAnalyzeRequest;
import com.costpilot.agent.dto.AgentServiceAnalyzeResponse;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentAnalysisServiceTest {

    private AwsAccountRepository awsAccountRepository;
    private CostQueryService costQueryService;
    private AgentServiceClient agentServiceClient;
    private AgentAnalysisService service;

    @BeforeEach
    void setUp() {
        awsAccountRepository = mock(AwsAccountRepository.class);
        costQueryService = mock(CostQueryService.class);
        agentServiceClient = mock(AgentServiceClient.class);
        service = new AgentAnalysisService(
                awsAccountRepository,
                costQueryService,
                agentServiceClient
        );
    }

    @Test
    void analysisUsesOnlyTheSelectedAccountsStoredBillingRecords() {
        UUID accountId = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountId)).thenReturn(true);
        when(costQueryService.getCostsByAccount(accountId)).thenReturn(List.of(
                new CostRecordResponse(
                        8L,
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
        when(agentServiceClient.analyze(any(AgentServiceAnalyzeRequest.class)))
                .thenReturn(new AgentServiceAnalyzeResponse("EC2 is the largest cost driver."));

        var result = service.analyze(new AgentAnalyzeRequest("Review these costs", accountId));

        assertEquals("EC2 is the largest cost driver.", result.analysis());
        verify(agentServiceClient).ensureConfigured();
        verify(agentServiceClient).analyze(new AgentServiceAnalyzeRequest(
                "Review these costs",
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
    void missingAccountDoesNotSendAnAnalysisRequest() {
        UUID accountId = UUID.randomUUID();
        when(awsAccountRepository.existsById(accountId)).thenReturn(false);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.analyze(new AgentAnalyzeRequest("Review these costs", accountId))
        );

        assertEquals(404, exception.getStatusCode().value());
        verify(costQueryService, never()).getCostsByAccount(any());
        verify(agentServiceClient, never()).analyze(any());
    }
}
