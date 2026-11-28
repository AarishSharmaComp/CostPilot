package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentBillingRecord;
import com.costpilot.agent.dto.AgentChatRequest;
import com.costpilot.agent.dto.AgentChatResponse;
import com.costpilot.agent.dto.AgentServiceChatRequest;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.service.CostQueryService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AgentChatService {

    private final AwsAccountRepository awsAccountRepository;
    private final CostQueryService costQueryService;
    private final AgentServiceClient agentServiceClient;

    public AgentChatService(
            AwsAccountRepository awsAccountRepository,
            CostQueryService costQueryService,
            AgentServiceClient agentServiceClient
    ) {
        this.awsAccountRepository = awsAccountRepository;
        this.costQueryService = costQueryService;
        this.agentServiceClient = agentServiceClient;
    }

    public AgentChatResponse chat(AgentChatRequest request) {
        if (!awsAccountRepository.existsById(request.accountId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }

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

        AgentServiceChatRequest agentRequest = new AgentServiceChatRequest(
                request.message().trim(),
                billingRecords
        );
        return new AgentChatResponse(agentServiceClient.chat(agentRequest).response());
    }
}
