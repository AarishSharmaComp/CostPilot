package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentServiceChatRequest;
import com.costpilot.agent.dto.AgentServiceChatResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.nio.charset.StandardCharsets;

@Component
public class AgentServiceClient {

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

    public AgentServiceChatResponse chat(AgentServiceChatRequest request) {
        if (internalSecret == null
                || internalSecret.isBlank()
                || internalSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new AgentServiceUnavailableException();
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(INTERNAL_SECRET_HEADER, internalSecret);

        try {
            ResponseEntity<AgentServiceChatResponse> response = restTemplate.exchange(
                    baseUrl + "/api/agent/chat",
                    HttpMethod.POST,
                    new HttpEntity<>(request, headers),
                    AgentServiceChatResponse.class
            );
            AgentServiceChatResponse body = response.getBody();
            if (body == null || body.response() == null || body.response().isBlank()) {
                throw new AgentServiceUnavailableException();
            }
            return body;
        } catch (RestClientException exception) {
            // Do not include upstream response bodies or request headers in logs or API errors.
            throw new AgentServiceUnavailableException();
        }
    }
}
