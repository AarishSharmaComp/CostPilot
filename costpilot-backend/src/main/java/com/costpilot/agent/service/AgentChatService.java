package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentBillingRecord;
import com.costpilot.agent.dto.AgentChatRequest;
import com.costpilot.agent.dto.AgentChatResponse;
import com.costpilot.agent.dto.AgentServiceChatRequest;
import com.costpilot.agent.dto.AgentServiceChatResponse;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.cost.service.CostQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AgentChatService {

    private static final Logger logger = LoggerFactory.getLogger(AgentChatService.class);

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
        logger.info("chat.stage=chat_service_entered");
        if (!awsAccountRepository.existsById(request.accountId())) {
            logger.warn("chat.failure=selected_account_not_found");
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }
        logger.info("chat.stage=selected_account_validated");

        // Fail before querying costs when the required Spring-to-FastAPI secret is absent.
        agentServiceClient.ensureConfigured();
        logger.info("chat.stage=agent_service_configuration_validated");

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
        logger.info("chat.stage=account_scoped_billing_context_loaded");

        AgentServiceChatRequest agentRequest = new AgentServiceChatRequest(
                request.message().trim(),
                billingRecords
        );
        logger.info("chat.stage=forwarding_to_agent_service");
        AgentServiceChatResponse response = agentServiceClient.chat(agentRequest);
        logger.info("chat.stage=agent_service_response_received");
        return new AgentChatResponse(response.response());
    }
}
