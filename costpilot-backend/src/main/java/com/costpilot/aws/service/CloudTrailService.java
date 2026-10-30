package com.costpilot.aws.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.cloudtrail.model.CloudTrailException;
import software.amazon.awssdk.services.cloudtrail.model.Event;
import software.amazon.awssdk.services.cloudtrail.model.LookupAttribute;
import software.amazon.awssdk.services.cloudtrail.model.LookupAttributeKey;
import software.amazon.awssdk.services.cloudtrail.model.LookupEventsRequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CloudTrailService {

    private final ObjectMapper objectMapper;

    public CloudTrailService() {
    this.objectMapper = new ObjectMapper();
}

    public record TerminationEvent(
            String instanceId,
            String accountId,
            String region,
            Instant eventTime,
            String eventId
    ) {}

    /**
     * Queries CloudTrail event history for TerminateInstances events
     * in the region represented by the supplied client.
     *
     * Returned events are candidates for reconciliation. The caller must
     * verify account, region, and event ordering before changing a resource.
     */
    public List<TerminationEvent> findTerminationEvents(
            CloudTrailClient cloudTrailClient) {

        Instant endTime = Instant.now();
        Instant startTime = endTime.minus(90, ChronoUnit.DAYS);

        LookupEventsRequest request = LookupEventsRequest.builder()
                .lookupAttributes(
                        LookupAttribute.builder()
                                .attributeKey(LookupAttributeKey.EVENT_NAME)
                                .attributeValue("TerminateInstances")
                                .build()
                )
                .startTime(startTime)
                .endTime(endTime)
                .build();

        Map<String, TerminationEvent> eventsByKey = new LinkedHashMap<>();

        try {
            var pages = cloudTrailClient.lookupEventsPaginator(request);

            for (var page : pages) {
                for (Event event : page.events()) {
                    parseEvent(event, eventsByKey);
                }
            }
        } catch (CloudTrailException e) {
            throw new IllegalStateException(
                    "Failed to retrieve EC2 termination events from CloudTrail",
                    e
            );
        }
        System.out.println(
        "CloudTrail events found: " + eventsByKey.size()
);

        return new ArrayList<>(eventsByKey.values());
    }

    private void parseEvent(
            Event event,
            Map<String, TerminationEvent> eventsByKey) {

        if (event.cloudTrailEvent() == null
                || event.cloudTrailEvent().isBlank()) {
            return;
        }

        final JsonNode root;

        try {
            root = objectMapper.readTree(event.cloudTrailEvent());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Failed to parse CloudTrail event: " + event.eventId(),
                    e
            );
        }

        String accountId = textOrNull(root, "recipientAccountId");
        String region = textOrNull(root, "awsRegion");

        Instant eventTime = event.eventTime();

        if (eventTime == null || accountId == null || region == null) {
            return;
        }

        // Do not treat a failed API request as proof of termination.
        JsonNode errorCode = root.path("errorCode");
        if (!errorCode.isMissingNode() && !errorCode.isNull()
                && !errorCode.asText().isBlank()) {
            return;
        }

        JsonNode responseItems = root.path("responseElements")
                .path("instancesSet")
                .path("items");

        if (responseItems.isArray()) {
            for (JsonNode item : responseItems) {
                addEvent(
                        item.path("instanceId").asText(null),
                        accountId,
                        region,
                        eventTime,
                        event.eventId(),
                        eventsByKey
                );
            }
        }

        /*
         * Do not fall back to requestParameters here. A requested termination
         * is not sufficient evidence that termination succeeded. If the
         * response contains no instance IDs, leave the event unclassified.
         */
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);

        if (value.isMissingNode() || value.isNull()
                || value.asText().isBlank()) {
            return null;
        }

        return value.asText();
    }

    private void addEvent(
            String instanceId,
            String accountId,
            String region,
            Instant eventTime,
            String eventId,
            Map<String, TerminationEvent> eventsByKey) {

        if (instanceId == null
                || !instanceId.matches("i-[0-9a-fA-F]+")) {
            return;
        }

        String key = accountId + "|" + region + "|" + instanceId;

        TerminationEvent candidate = new TerminationEvent(
                instanceId,
                accountId,
                region,
                eventTime,
                eventId
        );

        TerminationEvent existing = eventsByKey.get(key);

        if (existing == null || candidate.eventTime().isAfter(existing.eventTime())) {
            eventsByKey.put(key, candidate);
        }
    }
}