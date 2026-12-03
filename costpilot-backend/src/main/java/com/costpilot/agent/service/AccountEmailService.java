package com.costpilot.agent.service;

import com.costpilot.agent.dto.AccountEmailRequest;
import com.costpilot.agent.dto.AccountEmailResponse;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsResourceRepository;
import com.costpilot.cost.dto.CostAmountResponse;
import com.costpilot.cost.service.CostQueryService;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.repository.RecommendationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AccountEmailService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AccountEmailService.class);
    private static final String FIXED_RECIPIENT = "campusconnektt@gmail.com";
    private static final Set<String> ALLOWED_SECTIONS = Set.of("SPEND", "RESOURCES", "RECOMMENDATIONS");

    private final AwsAccountRepository accountRepository;
    private final AwsResourceRepository resourceRepository;
    private final RecommendationRepository recommendationRepository;
    private final CostQueryService costQueryService;
    private final RestClient resendClient;
    private final String resendApiKey;
    private final String senderAddress;

    public AccountEmailService(
            AwsAccountRepository accountRepository,
            AwsResourceRepository resourceRepository,
            RecommendationRepository recommendationRepository,
            CostQueryService costQueryService,
            @Value("${costpilot.email.resend.api-key:}") String resendApiKey,
            @Value("${costpilot.email.from:}") String senderAddress
    ) {
        this.accountRepository = accountRepository;
        this.resourceRepository = resourceRepository;
        this.recommendationRepository = recommendationRepository;
        this.costQueryService = costQueryService;
        this.resendApiKey = resendApiKey == null ? "" : resendApiKey.trim();
        this.senderAddress = senderAddress == null ? "" : senderAddress.trim();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(5_000);
        requestFactory.setReadTimeout(15_000);
        this.resendClient = RestClient.builder()
                .baseUrl("https://api.resend.com")
                .requestFactory(requestFactory)
                .build();
    }

    public AccountEmailResponse sendAccountEmail(UUID accountId, AccountEmailRequest request) {
        AwsAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found"));

        if (resendApiKey.isBlank() || senderAddress.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email sending is not configured. Set the Resend API key and verified sender address."
            );
        }

        Set<String> sections = normalizeSections(request.sections());
        String accountName = safeSingleLine(account.getName());
        String subject = "CostPilot account update: " + accountName;
        String text = buildEmailBody(account, request.instructions(), sections);

        try {
            resendClient.post()
                    .uri("/emails")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + resendApiKey)
                    .body(Map.of(
                            "from", senderAddress,
                            "to", List.of(FIXED_RECIPIENT),
                            "subject", subject,
                            "text", text
                    ))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            LOGGER.warn("Resend rejected an account email request with HTTP status {}", status);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    explainResendFailure(status, exception.getResponseBodyAsString())
            );
        } catch (RuntimeException exception) {
            LOGGER.warn("Resend account email delivery failed: {}", exception.getClass().getSimpleName());
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Could not reach Resend to deliver the email. Try again later."
            );
        }

        return new AccountEmailResponse(
                "SENT",
                FIXED_RECIPIENT,
                subject,
                Instant.now()
        );
    }

    private String explainResendFailure(int status, String responseBody) {
        String response = responseBody == null ? "" : responseBody.toLowerCase(Locale.ROOT);
        if (response.contains("only send testing emails to your own email address")
                || response.contains("own email address")) {
            return "Resend's test sender only delivers to the email address on your Resend account. Use that address as the recipient, or verify a domain to send elsewhere.";
        }
        if (response.contains("domain") && response.contains("not verified")) {
            return "Resend rejected the sender address because its domain is not verified. Use onboarding@resend.dev for testing, or verify the sender domain.";
        }
        if (status == 401 || response.contains("api key is invalid") || response.contains("missing api key")) {
            return "Resend rejected the API key. Check COSTPILOT_RESEND_API_KEY in the root .env file, then rebuild the backend.";
        }
        if (status == 429) {
            return "Resend's sending limit was reached. Check the Resend dashboard and try again after the limit resets.";
        }
        if (status == 400 || status == 422) {
            return "Resend rejected the email details. Check the recipient address and sender setting.";
        }
        return "Resend returned HTTP " + status + ". Check the Resend Emails dashboard for the provider error.";
    }

    private Set<String> normalizeSections(Set<String> requestedSections) {
        if (requestedSections == null || requestedSections.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select at least one account detail to include.");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String section : requestedSections) {
            String value = section == null ? "" : section.trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_SECTIONS.contains(value)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The email contains an unsupported account detail.");
            }
            normalized.add(value);
        }
        return normalized;
    }

    private String buildEmailBody(AwsAccount account, String instructions, Set<String> sections) {
        StringBuilder body = new StringBuilder();
        body.append("CostPilot account update\n")
                .append("Account: ").append(safeSingleLine(account.getName())).append("\n")
                .append("AWS account ID: ").append(account.getAccountId()).append("\n")
                .append("Generated: ").append(Instant.now()).append("\n\n");

        if (sections.contains("SPEND")) appendSpend(body, account.getId());
        if (sections.contains("RESOURCES")) appendResources(body, account.getId());
        if (sections.contains("RECOMMENDATIONS")) appendRecommendations(body, account.getId());

        if (instructions != null && !instructions.isBlank()) {
            body.append("Note\n")
                    .append(instructions.trim())
                    .append("\n\n");
        }
        body.append("This report uses information currently stored in CostPilot. Sync the AWS account for the latest data.\n");
        return body.toString();
    }

    private void appendSpend(StringBuilder body, UUID accountId) {
        CostAmountResponse usage = costQueryService.getMonthlyGrossUsage(accountId);
        body.append("Current month usage spend\n");
        if (usage.currency() == null) {
            body.append("No current-month cost data is available yet. Run an AWS cost sync.\n\n");
            return;
        }
        body.append(usage.currency()).append(' ').append(usage.amount())
                .append(" (gross usage from CostPilot's stored current-month records)\n\n");
    }

    private void appendResources(StringBuilder body, UUID accountId) {
        List<AwsResource> resources = resourceRepository.findWithRegionByAwsAccount_Id(accountId);
        long running = resources.stream().filter(resource -> "running".equalsIgnoreCase(resource.getStatus())).count();
        long stopped = resources.stream().filter(resource -> "stopped".equalsIgnoreCase(resource.getStatus())).count();
        body.append("Discovered resources\n")
                .append("Total: ").append(resources.size())
                .append("; running: ").append(running)
                .append("; stopped: ").append(stopped).append("\n");
        if (resources.isEmpty()) {
            body.append("No resources are stored yet. Run an AWS resource sync.\n\n");
            return;
        }
        resources.stream().limit(25).forEach(resource -> body
                .append("• ").append(safeSingleLine(resource.getResourceName() == null
                        ? resource.getResourceId() : resource.getResourceName()))
                .append(" — ").append(safeSingleLine(resource.getServiceName()))
                .append(' ').append(safeSingleLine(resource.getInstanceType()))
                .append("; ").append(safeSingleLine(resource.getStatus()))
                .append(resource.getRegion() == null ? "" : "; " + resource.getRegion().getCode())
                .append('\n'));
        if (resources.size() > 25) body.append("Showing the first 25 resources.\n");
        body.append('\n');
    }

    private void appendRecommendations(StringBuilder body, UUID accountId) {
        List<Recommendation> recommendations = recommendationRepository.findByAwsAccount_Id(accountId);
        long pending = recommendations.stream()
                .filter(recommendation -> "PENDING".equalsIgnoreCase(recommendation.getStatus()))
                .count();
        body.append("Recommendations\n")
                .append("Total: ").append(recommendations.size())
                .append("; pending approval: ").append(pending).append('\n');
        if (recommendations.isEmpty()) {
            body.append("No recommendations have been generated.\n\n");
            return;
        }
        List<Recommendation> ordered = new ArrayList<>(recommendations);
        ordered.sort((left, right) -> {
            boolean leftPending = "PENDING".equalsIgnoreCase(left.getStatus());
            boolean rightPending = "PENDING".equalsIgnoreCase(right.getStatus());
            return Boolean.compare(rightPending, leftPending);
        });
        ordered.stream().limit(15).forEach(recommendation -> {
            body.append("• ").append(safeSingleLine(recommendation.getTitle()))
                    .append(" [").append(safeSingleLine(recommendation.getStatus())).append(']');
            BigDecimal savings = recommendation.getEstimatedMonthlySavings();
            if (savings != null && savings.signum() > 0) {
                body.append(" — estimated monthly savings: ")
                        .append(savings)
                        .append(" (currency is not stored with this recommendation)");
            }
            body.append('\n');
        });
        if (ordered.size() > 15) body.append("Showing the first 15 recommendations.\n");
        body.append('\n');
    }

    private String safeSingleLine(String value) {
        return value == null ? "—" : value.replace('\r', ' ').replace('\n', ' ').trim();
    }
}
