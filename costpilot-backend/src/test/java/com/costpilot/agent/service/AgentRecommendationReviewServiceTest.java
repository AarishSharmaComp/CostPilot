package com.costpilot.agent.service;

import com.costpilot.agent.dto.AgentRecommendationReviewRequest;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewRequest;
import com.costpilot.agent.dto.AgentServiceRecommendationReviewResponse;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.repository.RecommendationEvidenceRepository;
import com.costpilot.recommendation.repository.RecommendationRepository;
import com.costpilot.aws.entity.AwsAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentRecommendationReviewServiceTest {

    private RecommendationRepository recommendationRepository;
    private RecommendationEvidenceRepository evidenceRepository;
    private AgentServiceClient agentServiceClient;
    private AgentRecommendationReviewService service;

    @BeforeEach
    void setUp() {
        recommendationRepository = mock(RecommendationRepository.class);
        evidenceRepository = mock(RecommendationEvidenceRepository.class);
        agentServiceClient = mock(AgentServiceClient.class);
        service = new AgentRecommendationReviewService(
                recommendationRepository,
                evidenceRepository,
                agentServiceClient
        );
    }

    @Test
    void reviewUsesPersistedRecommendationAndReturnsAdvisoryResult() {
        UUID recommendationId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Recommendation recommendation = mock(Recommendation.class);
        AwsAccount account = mock(AwsAccount.class);
        when(recommendationRepository.findWithAccountAndResourceById(recommendationId))
                .thenReturn(Optional.of(recommendation));
        when(recommendation.getAwsAccount()).thenReturn(account);
        when(account.getId()).thenReturn(accountId);
        when(recommendation.getId()).thenReturn(recommendationId);
        when(recommendation.getTitle()).thenReturn("Reduce EC2 size");
        when(evidenceRepository.findByRecommendation_Id(recommendationId)).thenReturn(List.of());
        when(agentServiceClient.reviewRecommendation(any(AgentServiceRecommendationReviewRequest.class)))
                .thenReturn(new AgentServiceRecommendationReviewResponse(
                        "NEEDS_MORE_EVIDENCE",
                        false,
                        0.0,
                        "Collect more utilization evidence.",
                        List.of("memory metrics"),
                        "Collect memory metrics.",
                        List.of()
                ));

        var result = service.review(new AgentRecommendationReviewRequest(recommendationId, accountId));

        assertAll(
                () -> assertEquals("NEEDS_MORE_EVIDENCE", result.validationStatus()),
                () -> assertEquals(false, result.technicallyValid()),
                () -> assertEquals(List.of("memory metrics"), result.missingEvidence())
        );
        ArgumentCaptor<AgentServiceRecommendationReviewRequest> requestCaptor =
                ArgumentCaptor.forClass(AgentServiceRecommendationReviewRequest.class);
        verify(agentServiceClient).reviewRecommendation(requestCaptor.capture());
        Map<String, Object> snapshot = requestCaptor.getValue().recommendation();
        assertEquals("Reduce EC2 size", snapshot.get("title"));
        assertEquals(List.of(), snapshot.get("evidence"));
        assertFalse(snapshot.containsKey("accountId"));
    }

    @Test
    void anotherAccountsRecommendationCannotBeReviewed() {
        UUID recommendationId = UUID.randomUUID();
        UUID requestedAccountId = UUID.randomUUID();
        Recommendation recommendation = mock(Recommendation.class);
        AwsAccount account = mock(AwsAccount.class);
        when(recommendationRepository.findWithAccountAndResourceById(recommendationId))
                .thenReturn(Optional.of(recommendation));
        when(recommendation.getAwsAccount()).thenReturn(account);
        when(account.getId()).thenReturn(UUID.randomUUID());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.review(new AgentRecommendationReviewRequest(
                        recommendationId,
                        requestedAccountId
                ))
        );

        assertEquals(404, exception.getStatusCode().value());
        verify(agentServiceClient, never()).reviewRecommendation(any());
    }
}
