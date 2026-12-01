package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentServiceChatRequest;
import com.costpilot.agent.dto.AgentServiceChatResponse;
import com.costpilot.agent.dto.AgentServiceAnalyzeRequest;
import com.costpilot.agent.dto.AgentServiceAnalyzeResponse;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewRequest;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.nio.charset.StandardCharsets;

@Component
public class AgentServiceClient {

    private static final Logger logger = LoggerFactory.getLogger(AgentServiceClient.class);
    private static final String INTERNAL_SECRET_HEADER = "X-CostPilot-Agent-Secret";

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String internalSecret;

    @Autowired
    public AgentServiceClient(
            @Value("${costpilot.agent.url:http://localhost:8000}") String baseUrl,
            @Value("${costpilot.agent.internal-secret:}") String internalSecret,
            @Value("${costpilot.agent.connect-timeout:3s}") Duration connectTimeout,
            @Value("${costpilot.agent.read-timeout:120s}") Duration readTimeout
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        this.restTemplate = new RestTemplate(requestFactory);
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.internalSecret = internalSecret;
    }

    AgentServiceClient(RestTemplate restTemplate, String baseUrl, String internalSecret) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.internalSecret = internalSecret;
    }

    public void ensureConfigured() {
        if (internalSecret == null
                || internalSecret.isBlank()
                || internalSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            logger.warn("chat.failure=missing_or_invalid_agent_service_secret");
            throw new AgentServiceUnavailableException();
        }
    }

    public AgentServiceChatResponse chat(AgentServiceChatRequest request) {
        logger.info("chat.stage=agent_service_client_entered");
        ensureConfigured();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(INTERNAL_SECRET_HEADER, internalSecret);

        try {
            logger.info("chat.stage=fastapi_request_sending");
            ResponseEntity<AgentServiceChatResponse> response = restTemplate.exchange(
                    baseUrl + "/api/agent/chat",
                    HttpMethod.POST,
                    new HttpEntity<>(request, headers),
                    AgentServiceChatResponse.class
            );
            AgentServiceChatResponse body = response.getBody();
            if (body == null || body.response() == null || body.response().isBlank()) {
                logger.warn("chat.failure=empty_fastapi_response");
                throw new AgentServiceUnavailableException();
            }
            logger.info("chat.stage=fastapi_response_received");
            return body;
        } catch (HttpStatusCodeException exception) {
            // Log status only; never include the FastAPI response body or request headers.
            logger.warn(
                    "chat.failure=fastapi_http_status status={}",
                    exception.getStatusCode().value()
            );
            throw new AgentServiceUnavailableException();
        } catch (ResourceAccessException exception) {
            Throwable cause = exception.getMostSpecificCause();
            logger.warn(
                    "chat.failure=agent_service_connection cause={}",
                    cause == null ? exception.getClass().getSimpleName()
                            : cause.getClass().getSimpleName()
            );
            throw new AgentServiceUnavailableException();
        } catch (RestClientException exception) {
            logger.warn(
                    "chat.failure=agent_service_request cause={}",
                    exception.getClass().getSimpleName()
            );
            // Do not include upstream response bodies or request headers in logs or API errors.
            throw new AgentServiceUnavailableException();
        }
    }

    public AgentServiceAnalyzeResponse analyze(AgentServiceAnalyzeRequest request) {
        AgentServiceAnalyzeResponse body = postAgentRequest(
                "/api/agent/analyze",
                request,
                AgentServiceAnalyzeResponse.class
        );
        if (body.analysis() == null || body.analysis().isBlank()) {
            throw new AgentServiceUnavailableException();
        }
        return body;
    }

    public AgentServiceRecommendationReviewResponse reviewRecommendation(
            AgentServiceRecommendationReviewRequest request
    ) {
        AgentServiceRecommendationReviewResponse body = postAgentRequest(
                "/api/agent/validate-recommendation",
                request,
                AgentServiceRecommendationReviewResponse.class
        );
        if (body.validationStatus() == null
                || body.technicallyValid() == null
                || body.confidenceAdjustment() == null
                || body.reasoning() == null
                || body.missingEvidence() == null
                || body.suggestedAction() == null
                || body.safetyConcerns() == null) {
            throw new AgentServiceUnavailableException();
        }
        return body;
    }

    private <T> T postAgentRequest(String route, Object request, Class<T> responseType) {
        ensureConfigured();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(INTERNAL_SECRET_HEADER, internalSecret);

        try {
            ResponseEntity<T> response = restTemplate.exchange(
                    baseUrl + route,
                    HttpMethod.POST,
                    new HttpEntity<>(request, headers),
                    responseType
            );
            if (response.getBody() == null) {
                logger.warn("agent_service.failure=empty_response route={}", route);
                throw new AgentServiceUnavailableException();
            }
            return response.getBody();
        } catch (HttpStatusCodeException exception) {
            logger.warn(
                    "agent_service.failure=http_status route={} status={}",
                    route,
                    exception.getStatusCode().value()
            );
            throw new AgentServiceUnavailableException();
        } catch (ResourceAccessException exception) {
            Throwable cause = exception.getMostSpecificCause();
            logger.warn(
                    "agent_service.failure=connection route={} cause={}",
                    route,
                    cause == null ? exception.getClass().getSimpleName()
                            : cause.getClass().getSimpleName()
            );
            throw new AgentServiceUnavailableException();
        } catch (RestClientException exception) {
            logger.warn(
                    "agent_service.failure=request route={} cause={}",
                    route,
                    exception.getClass().getSimpleName()
            );
            throw new AgentServiceUnavailableException();
        }
    }
}
