package com.costpilot.recommendation.service;

import com.costpilot.aws.service.AwsEc2ClientFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.pricing.PricingClient;
import software.amazon.awssdk.services.pricing.model.Filter;
import software.amazon.awssdk.services.pricing.model.GetProductsRequest;
import software.amazon.awssdk.services.pricing.model.GetProductsResponse;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Retrieves current public Linux shared-tenancy EC2 On-Demand list prices. */
@Service
public class Ec2OnDemandPricingService {

    private static final Logger LOGGER = LoggerFactory.getLogger(Ec2OnDemandPricingService.class);
    private static final int HOURS_PER_MONTH = 730;
    private static final Duration CACHE_TTL = Duration.ofHours(24);

    private final AwsEc2ClientFactory clientFactory;
    private final ObjectMapper objectMapper;
    private final ConcurrentMap<PriceKey, PriceQuote> cache = new ConcurrentHashMap<>();

    public Ec2OnDemandPricingService(
            AwsEc2ClientFactory clientFactory,
            ObjectMapper objectMapper
    ) {
        this.clientFactory = clientFactory;
        this.objectMapper = objectMapper;
    }

    public PriceQuote getPrice(String regionCode, String instanceType) {
        if (regionCode == null || regionCode.isBlank()
                || instanceType == null || instanceType.isBlank()) {
            return null;
        }
        PriceKey key = new PriceKey(regionCode.trim(), instanceType.trim());
        return cache.compute(key, (ignored, cached) ->
                cached != null && isFresh(cached) ? cached : loadPrice(key));
    }

    private boolean isFresh(PriceQuote quote) {
        try {
            return Instant.parse(quote.fetchedAt()).plus(CACHE_TTL).isAfter(Instant.now());
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private PriceQuote loadPrice(PriceKey key) {
        Region region = Region.of(key.regionCode());
        if (region.metadata() == null || region.metadata().description() == null
                || region.metadata().description().isBlank()) {
            return null;
        }

        Set<BigDecimal> hourlyRates = new HashSet<>();
        String effectiveDate = null;
        String nextToken = null;
        Set<String> seenTokens = new HashSet<>();
        try (PricingClient client = clientFactory.createPricingClient()) {
            do {
                GetProductsRequest.Builder request = GetProductsRequest.builder()
                        .serviceCode("AmazonEC2")
                        .formatVersion("aws_v1")
                        .maxResults(100)
                        .filters(
                                filter("instanceType", key.instanceType()),
                                filter("location", region.metadata().description()),
                                filter("locationType", "AWS Region"),
                                filter("productFamily", "Compute Instance"),
                                filter("operatingSystem", "Linux"),
                                filter("tenancy", "Shared"),
                                filter("preInstalledSw", "NA"),
                                filter("licenseModel", "No License required"),
                                filter("capacitystatus", "Used"),
                                filter("operation", "RunInstances")
                        );
                if (nextToken != null) {
                    request.nextToken(nextToken);
                }

                GetProductsResponse response = client.getProducts(request.build());
                for (String productJson : response.priceList()) {
                    PriceTerm term = hourlyOnDemandPrice(productJson, key, region.metadata().description());
                    if (term != null) {
                        hourlyRates.add(term.hourlyRate());
                        if (effectiveDate == null || term.effectiveDate().compareTo(effectiveDate) > 0) {
                            effectiveDate = term.effectiveDate();
                        }
                    }
                }

                nextToken = response.nextToken();
                if (nextToken != null && !seenTokens.add(nextToken)) {
                    LOGGER.warn("AWS Price List repeated a pagination token for {} in {}",
                            key.instanceType(), key.regionCode());
                    return null;
                }
            } while (nextToken != null);
        } catch (RuntimeException exception) {
            LOGGER.warn("AWS On-Demand price lookup failed for {} in {}",
                    key.instanceType(), key.regionCode());
            return null;
        }

        // Multiple different hourly rates for the same exact product filters are
        // ambiguous. Do not turn that into a savings estimate.
        if (hourlyRates.size() != 1) {
            return null;
        }
        return new PriceQuote(
                key.regionCode(),
                key.instanceType(),
                "USD",
                hourlyRates.iterator().next(),
                effectiveDate,
                Instant.now().toString(),
                HOURS_PER_MONTH
        );
    }

    private PriceTerm hourlyOnDemandPrice(
            String productJson,
            PriceKey key,
            String location
    ) {
        try {
            JsonNode root = objectMapper.readTree(productJson);
            JsonNode attributes = root.path("product").path("attributes");
            if (!matches(attributes.path("instanceType").asText(), key.instanceType())
                    || !matches(attributes.path("location").asText(), location)
                    || !matches(attributes.path("operatingSystem").asText(), "Linux")
                    || !matches(attributes.path("tenancy").asText(), "Shared")
                    || !matches(attributes.path("preInstalledSw").asText(), "NA")
                    || !matches(attributes.path("licenseModel").asText(), "No License required")
                    || !matches(attributes.path("capacitystatus").asText(), "Used")
                    || !matches(root.path("product").path("productFamily").asText(), "Compute Instance")) {
                return null;
            }

            JsonNode onDemandTerms = root.path("terms").path("OnDemand");
            var offerFields = onDemandTerms.fields();
            while (offerFields.hasNext()) {
                JsonNode offer = offerFields.next().getValue();
                var dimensions = offer.path("priceDimensions").fields();
                while (dimensions.hasNext()) {
                    JsonNode dimension = dimensions.next().getValue();
                    if (!"Hrs".equals(dimension.path("unit").asText())
                            || !"0".equals(dimension.path("beginRange").asText())) {
                        continue;
                    }
                    String amount = dimension.path("pricePerUnit").path("USD").asText();
                    if (amount.isBlank()) {
                        continue;
                    }
                    return new PriceTerm(
                            new BigDecimal(amount),
                            offer.path("effectiveDate").asText("")
                    );
                }
            }
        } catch (Exception exception) {
            LOGGER.warn("AWS Price List returned an unreadable EC2 product for {} in {}",
                    key.instanceType(), key.regionCode());
        }
        return null;
    }

    private Filter filter(String field, String value) {
        return Filter.builder().type("TERM_MATCH").field(field).value(value).build();
    }

    private boolean matches(String actual, String expected) {
        return expected.equals(actual);
    }

    public record PriceQuote(
            String region,
            String instanceType,
            String currency,
            BigDecimal hourlyRate,
            String effectiveDate,
            String fetchedAt,
            int hoursPerMonth
    ) {
        public BigDecimal monthlyRate() {
            return hourlyRate.multiply(BigDecimal.valueOf(hoursPerMonth));
        }
    }

    private record PriceKey(String regionCode, String instanceType) {
    }

    private record PriceTerm(BigDecimal hourlyRate, String effectiveDate) {
    }
}
