package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentAnalyzeRequest;
import com.costpilot.agent.dto.AgentAnalyzeResponse;
import com.costpilot.agent.dto.AgentBillingRecord;
import com.costpilot.agent.dto.AgentServiceAnalyzeRequest;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.service.CostQueryService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AgentAnalysisService {

    private final AwsAccountRepository awsAccountRepository;
    private final CostQueryService costQueryService;
    private final AgentServiceClient agentServiceClient;

    public AgentAnalysisService(
            AwsAccountRepository awsAccountRepository,
            CostQueryService costQueryService,
            AgentServiceClient agentServiceClient
    ) {
        this.awsAccountRepository = awsAccountRepository;
        this.costQueryService = costQueryService;
        this.agentServiceClient = agentServiceClient;
    }

    public AgentAnalyzeResponse analyze(AgentAnalyzeRequest request) {
        if (!awsAccountRepository.existsById(request.accountId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }
        agentServiceClient.ensureConfigured();

        var billingRecords = costQueryService.getCostsByAccount(request.accountId())
                .stream()
                .map(record -> new AgentBillingRecord(
                        record.getBillingDate(),
                        record.getServiceName(),
                        record.getUnblendedCost(),
                        record.getCurrency(),
                        record.getRecordType()
                ))
                .toList();

        var response = agentServiceClient.analyze(new AgentServiceAnalyzeRequest(
                request.question().trim(),
                billingRecords
        ));
        return new AgentAnalyzeResponse(response.analysis());
    }
}
