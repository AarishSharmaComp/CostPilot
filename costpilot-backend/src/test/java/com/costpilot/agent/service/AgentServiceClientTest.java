package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentBillingRecord;
import com.costpilot.agent.dto.AgentServiceAnalyzeRequest;
import com.costpilot.agent.dto.AgentServiceAnalyzeResponse;
import com.costpilot.agent.dto.AgentServiceChatRequest;
import com.costpilot.agent.dto.AgentServiceChatResponse;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewRequest;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.Map;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.FORBIDDEN;

class AgentServiceClientTest {

    private static final String TEST_SERVICE_SECRET = "unit-test-secret-0123456789abcdef";

    @Test
    void springContextCreatesClientUsingConfiguredConstructor() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(AgentServiceClient.class);
            context.refresh();

            assertNotNull(context.getBean(AgentServiceClient.class));
        }
    }

    @Test
    void sendsInternalSecretAndParsesTheAgentResponse() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("http://agent-service/api/agent/chat"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-CostPilot-Agent-Secret", TEST_SERVICE_SECRET))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"message":"Summarize costs","billingRecords":[
                          {"billingDate":"2026-11-01","serviceName":"Amazon EC2",
                           "unblendedCost":12.5,"currency":"USD","recordType":"Usage"}
                        ]}
                        """))
                .andRespond(withSuccess("{\"response\":\"Costs summarized.\"}", MediaType.APPLICATION_JSON));

        AgentServiceClient client = new AgentServiceClient(
                restTemplate,
                "http://agent-service/",
                TEST_SERVICE_SECRET
        );
        AgentServiceChatResponse response = client.chat(new AgentServiceChatRequest(
                "Summarize costs",
                List.of(new AgentBillingRecord(
                        LocalDate.parse("2026-11-01"),
                        "Amazon EC2",
                        new java.math.BigDecimal("12.50"),
                        "USD",
                        "Usage"
                ))
        ));

        assertEquals("Costs summarized.", response.response());
        server.verify();
    }

    @Test
    void missingInternalSecretFailsClosedWithoutCallingAgent() {
        AgentServiceClient client = new AgentServiceClient(
                new RestTemplate(),
                "http://agent-service",
                " "
        );

        assertThrows(AgentServiceUnavailableException.class, () -> client.chat(
                new AgentServiceChatRequest("hello", List.of())
        ));
    }

    @Test
    void upstreamAuthenticationFailureIsMappedWithoutReturningItsBody() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("http://agent-service/api/agent/chat"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"detail\":\"unit-test-secret leaked\"}"));
        AgentServiceClient client = new AgentServiceClient(
                restTemplate,
                "http://agent-service",
                TEST_SERVICE_SECRET
        );

        AgentServiceUnavailableException exception = assertThrows(
                AgentServiceUnavailableException.class,
                () -> client.chat(new AgentServiceChatRequest("hello", List.of()))
        );

        assertFalse(exception.getMessage().contains("unit-test-secret"));
        server.verify();
    }

    @Test
    void upstreamAgentFailureIsMappedWithoutReturningItsBody() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("http://agent-service/api/agent/chat"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(BAD_GATEWAY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"detail\":\"upstream model failure\"}"));
        AgentServiceClient client = new AgentServiceClient(
                restTemplate,
                "http://agent-service",
                TEST_SERVICE_SECRET
        );

        AgentServiceUnavailableException exception = assertThrows(
                AgentServiceUnavailableException.class,
                () -> client.chat(new AgentServiceChatRequest("hello", List.of()))
        );

        assertFalse(exception.getMessage().contains("upstream model failure"));
        server.verify();
    }

    @Test
    void sendsAccountAnalysisThroughAuthenticatedAgentRoute() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("http://agent-service/api/agent/analyze"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-CostPilot-Agent-Secret", TEST_SERVICE_SECRET))
                .andExpect(content().json("""
                        {"question":"Review these costs","billingRecords":[]}
                        """))
                .andRespond(withSuccess(
                        "{\"analysis\":\"Top cost driver: EC2.\"}",
                        MediaType.APPLICATION_JSON
                ));
        AgentServiceClient client = new AgentServiceClient(
                restTemplate,
                "http://agent-service",
                TEST_SERVICE_SECRET
        );

        AgentServiceAnalyzeResponse response = client.analyze(
                new AgentServiceAnalyzeRequest("Review these costs", List.of())
        );

        assertEquals("Top cost driver: EC2.", response.analysis());
        server.verify();
    }

    @Test
    void sendsRecommendationReviewAndParsesSnakeCaseResponse() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("http://agent-service/api/agent/validate-recommendation"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-CostPilot-Agent-Secret", TEST_SERVICE_SECRET))
                .andExpect(content().json("""
                        {"recommendation":{"title":"Reduce EC2 size"}}
                        """))
                .andRespond(withSuccess("""
                        {
                          "validation_status":"NEEDS_MORE_EVIDENCE",
                          "technically_valid":false,
                          "confidence_adjustment":0.0,
                          "reasoning":"Collect more utilization evidence.",
                          "missing_evidence":["memory metrics"],
                          "suggested_action":"Collect memory metrics.",
                          "safety_concerns":[]
                        }
                        """, MediaType.APPLICATION_JSON));
        AgentServiceClient client = new AgentServiceClient(
                restTemplate,
                "http://agent-service",
                TEST_SERVICE_SECRET
        );

        var response = client.reviewRecommendation(
                new AgentServiceRecommendationReviewRequest(Map.of("title", "Reduce EC2 size"))
        );

        assertEquals("NEEDS_MORE_EVIDENCE", response.validationStatus());
        assertEquals(List.of("memory metrics"), response.missingEvidence());
        server.verify();
    }
}
