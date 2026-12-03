package com.costpilot.recommendation.service;

import com.costpilot.aws.dto.MetricQualityResponse;
import com.costpilot.audit.service.AuditEventService;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.service.Ec2InstanceSnapshot;
import com.costpilot.aws.service.Ec2InstanceSpecificationService;
import com.costpilot.aws.service.MetricObservationQualityService;
import com.costpilot.recommendation.entity.Recommendation;
import com.costpilot.recommendation.entity.RecommendationEvidence;
import com.costpilot.recommendation.repository.RecommendationEvidenceRepository;
import com.costpilot.recommendation.repository.RecommendationRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class RecommendationGenerationService {

    private static final int HOURS_PER_MONTH = 730;
    private static final double MAX_PROJECTED_CPU_P95 = 60.0;
    private static final double MAX_PROJECTED_CPU_P99 = 85.0;
    private static final double MAX_PROJECTED_MEMORY_P95 = 70.0;
    private static final double MAX_PROJECTED_MEMORY_P99 = 90.0;

    private final com.costpilot.aws.repository.AwsResourceRepository awsResourceRepository;
    private final RecommendationRepository recommendationRepository;
    private final RecommendationEvidenceRepository recommendationEvidenceRepository;
    private final MetricObservationQualityService metricQualityService;
    private final Ec2InstanceSpecificationService instanceSpecificationService;
    private final Ec2OnDemandPricingService pricingService;
    private final ObjectMapper objectMapper;
    private final AuditEventService auditEventService;

    public RecommendationGenerationService(
            com.costpilot.aws.repository.AwsResourceRepository awsResourceRepository,
            RecommendationRepository recommendationRepository,
            RecommendationEvidenceRepository recommendationEvidenceRepository,
            MetricObservationQualityService metricQualityService,
            Ec2InstanceSpecificationService instanceSpecificationService,
            Ec2OnDemandPricingService pricingService,
            ObjectMapper objectMapper,
            AuditEventService auditEventService
    ) {
        this.awsResourceRepository = awsResourceRepository;
        this.recommendationRepository = recommendationRepository;
        this.recommendationEvidenceRepository = recommendationEvidenceRepository;
        this.metricQualityService = metricQualityService;
        this.instanceSpecificationService = instanceSpecificationService;
        this.pricingService = pricingService;
        this.objectMapper = objectMapper;
        this.auditEventService = auditEventService;
    }

    @Transactional
    public int generateEc2Recommendations(UUID awsAccountId) {
        if (awsAccountId == null) {
            return 0;
        }

        List<AwsResource> resources = awsResourceRepository.findByAwsAccount_Id(awsAccountId);
        int generatedCount = 0;

        for (AwsResource resource : resources) {
            if (!isRunningEc2Instance(resource)) {
                continue;
            }

            // Retire only the old CPU-only placeholder produced by the previous
            // rule. Preserve its evidence and status history for review.
            if (hasActionableRecommendationOrRetireLegacy(resource.getId())) {
                continue;
            }

            Ec2InstanceSnapshot snapshot = readCompatibleSnapshot(resource);
            if (snapshot == null) {
                continue;
            }

            Map<String, MetricQualityResponse> qualityByName = new LinkedHashMap<>();
            metricQualityService.getQuality(resource.getId())
                    .forEach(item -> qualityByName.put(item.metricName(), item));
            MetricQualityResponse cpu = qualityByName.get("CPUUtilization");
            MetricQualityResponse memory = qualityByName.get("mem_used_percent");
            if (!isReliable(cpu) || !isReliable(memory)
                    || !hasDownsizeHeadroom(cpu, memory)) {
                continue;
            }

            Candidate candidate = findCompatibleCandidate(resource, snapshot, cpu, memory);
            if (candidate == null) {
                continue;
            }

            String regionCode = resource.getRegion().getCode();
            Ec2OnDemandPricingService.PriceQuote currentPrice =
                    pricingService.getPrice(regionCode, snapshot.instanceType());
            Ec2OnDemandPricingService.PriceQuote targetPrice =
                    pricingService.getPrice(regionCode, candidate.instanceType());
            if (currentPrice == null || targetPrice == null
                    || !currentPrice.currency().equals(targetPrice.currency())) {
                continue;
            }

            BigDecimal monthlyCurrent = currentPrice.monthlyRate().setScale(2, RoundingMode.HALF_UP);
            BigDecimal monthlyTarget = targetPrice.monthlyRate().setScale(2, RoundingMode.HALF_UP);
            BigDecimal monthlySavings = monthlyCurrent.subtract(monthlyTarget)
                    .setScale(2, RoundingMode.HALF_UP);
            if (monthlySavings.signum() <= 0) {
                continue;
            }

            Recommendation recommendation = createRecommendation(
                    resource,
                    snapshot,
                    candidate,
                    cpu,
                    memory,
                    currentPrice,
                    targetPrice,
                    monthlyCurrent,
                    monthlyTarget,
                    monthlySavings
            );
            Recommendation saved = recommendationRepository.save(recommendation);
            saveMetricEvidence(saved, cpu, "CPU_UTILIZATION", "p95");
            saveMetricEvidence(saved, memory, "MEMORY_UTILIZATION", "p95");
            auditEventService.record(
                    "CostPilot recommendation engine",
                    "RECOMMENDATION_GENERATED",
                    "SUCCESS",
                    "Generated " + snapshot.instanceType() + " → " + candidate.instanceType()
                            + " with estimated monthly savings of " + monthlySavings + " "
                            + currentPrice.currency() + ".",
                    resource.getAwsAccount(),
                    resource,
                    saved.getId(),
                    null
            );
            generatedCount++;
        }

        return generatedCount;
    }

    private boolean isRunningEc2Instance(AwsResource resource) {
        return resource != null
                && "EC2".equalsIgnoreCase(resource.getServiceName())
                && "INSTANCE".equalsIgnoreCase(resource.getResourceType())
                && "running".equalsIgnoreCase(resource.getStatus())
                && resource.getAwsAccount() != null
                && resource.getRegion() != null
                && resource.getRegion().getCode() != null;
    }

    private Ec2InstanceSnapshot readCompatibleSnapshot(AwsResource resource) {
        try {
            Ec2InstanceSnapshot snapshot = Ec2InstanceSnapshot.readFromMetadata(
                    resource.getMetadata(),
                    objectMapper
            ).orElse(null);
            if (snapshot == null || !snapshot.isCompatibilityReady()
                    || !snapshot.instanceType().equals(resource.getInstanceType())
                    || !snapshot.region().equals(resource.getRegion().getCode())
                    || !"default".equalsIgnoreCase(snapshot.tenancy())
                    || !"hvm".equalsIgnoreCase(snapshot.virtualizationType())
                    || !"Linux/UNIX".equalsIgnoreCase(snapshot.platformDetails())) {
                return null;
            }
            return snapshot;
        } catch (JsonProcessingException exception) {
            return null;
        }
    }

    private boolean isReliable(MetricQualityResponse metric) {
        return metric != null
                && "AVAILABLE".equals(metric.availability())
                && !metric.stale()
                && metric.p95() != null
                && metric.p99() != null
                && metric.coveragePercent() >= 90.0
                && metric.observationWindowStart() != null
                && metric.observationWindowEnd() != null
                && metric.actualSampleCount() > 0
                && metric.expectedSampleCount() > 0;
    }

    private boolean hasDownsizeHeadroom(
            MetricQualityResponse cpu,
            MetricQualityResponse memory
    ) {
        return cpu.p95() <= 40.0
                && cpu.p99() <= 80.0
                && memory.p95() <= 55.0
                && memory.p99() <= 85.0;
    }

    private Candidate findCompatibleCandidate(
            AwsResource resource,
            Ec2InstanceSnapshot snapshot,
            MetricQualityResponse cpu,
            MetricQualityResponse memory
    ) {
        String targetType = immediatelySmallerType(snapshot.instanceType());
        if (targetType == null) {
            return null;
        }

        try {
            InstanceTypeInfo current = instanceSpecificationService.getInstanceSpecification(
                    resource.getAwsAccount(),
                    snapshot.region(),
                    snapshot.instanceType()
            );
            InstanceTypeInfo target = instanceSpecificationService.getInstanceSpecification(
                    resource.getAwsAccount(),
                    snapshot.region(),
                    targetType
            );
            if (!instanceSpecificationService.getInstanceFamily(current)
                    .equals(instanceSpecificationService.getInstanceFamily(target))
                    || !supportsArchitecture(target, snapshot.architecture())) {
                return null;
            }

            int currentVcpus = instanceSpecificationService.getVCpuCount(current);
            int targetVcpus = instanceSpecificationService.getVCpuCount(target);
            double currentMemory = instanceSpecificationService.getMemoryInGiB(current);
            double targetMemory = instanceSpecificationService.getMemoryInGiB(target);
            if (targetVcpus <= 0 || targetMemory <= 0
                    || targetVcpus >= currentVcpus
                    || targetMemory >= currentMemory) {
                return null;
            }

            // Skip burstable families because CPU-credit charges are not included
            // in the On-Demand compute estimate.
            String family = instanceSpecificationService.getInstanceFamily(current)
                    .toLowerCase(Locale.ROOT);
            if (family.startsWith("t")) {
                return null;
            }

            double cpuScale = (double) currentVcpus / targetVcpus;
            double memoryScale = currentMemory / targetMemory;
            double projectedCpuP95 = cpu.p95() * cpuScale;
            double projectedCpuP99 = cpu.p99() * cpuScale;
            double projectedMemoryP95 = memory.p95() * memoryScale;
            double projectedMemoryP99 = memory.p99() * memoryScale;
            if (projectedCpuP95 > MAX_PROJECTED_CPU_P95
                    || projectedCpuP99 > MAX_PROJECTED_CPU_P99
                    || projectedMemoryP95 > MAX_PROJECTED_MEMORY_P95
                    || projectedMemoryP99 > MAX_PROJECTED_MEMORY_P99) {
                return null;
            }

            return new Candidate(
                    targetType,
                    currentVcpus,
                    currentMemory,
                    targetVcpus,
                    targetMemory,
                    round(projectedCpuP95),
                    round(projectedCpuP99),
                    round(projectedMemoryP95),
                    round(projectedMemoryP99)
            );
        } catch (RuntimeException exception) {
            // A candidate absent from this Region, or unavailable to the role,
            // is not treated as compatible.
            return null;
        }
    }

    private boolean supportsArchitecture(InstanceTypeInfo instanceType, String architecture) {
        return instanceType.processorInfo() != null
                && instanceType.processorInfo().supportedArchitecturesAsStrings().stream()
                .anyMatch(supported -> supported.equalsIgnoreCase(architecture));
    }

    private String immediatelySmallerType(String instanceType) {
        int separator = instanceType == null ? -1 : instanceType.lastIndexOf('.');
        if (separator <= 0 || separator == instanceType.length() - 1) {
            return null;
        }

        String family = instanceType.substring(0, separator);
        String size = instanceType.substring(separator + 1).toLowerCase(Locale.ROOT);
        List<String> sizes = List.of(
                "nano", "micro", "small", "medium", "large", "xlarge",
                "2xlarge", "4xlarge", "8xlarge", "12xlarge", "16xlarge",
                "24xlarge", "32xlarge", "48xlarge"
        );
        int index = sizes.indexOf(size);
        return index <= 0 ? null : family + "." + sizes.get(index - 1);
    }

    private Recommendation createRecommendation(
            AwsResource resource,
            Ec2InstanceSnapshot snapshot,
            Candidate candidate,
            MetricQualityResponse cpu,
            MetricQualityResponse memory,
            Ec2OnDemandPricingService.PriceQuote currentPrice,
            Ec2OnDemandPricingService.PriceQuote targetPrice,
            BigDecimal monthlyCurrent,
            BigDecimal monthlyTarget,
            BigDecimal monthlySavings
    ) {
        Recommendation recommendation = new Recommendation();
        recommendation.setAwsAccount(resource.getAwsAccount());
        recommendation.setResource(resource);
        recommendation.setRecommendationType("RIGHTSIZE_EC2");
        recommendation.setTitle("EC2 instance may be oversized");
        recommendation.setDescription(
                "Consider changing " + snapshot.instanceType() + " to "
                        + candidate.instanceType() + " after application-level review."
        );
        recommendation.setCurrentConfiguration(toJson(currentConfiguration(
                snapshot,
                candidate,
                currentPrice,
                monthlyCurrent
        )));
        recommendation.setRecommendedConfiguration(toJson(recommendedConfiguration(
                snapshot,
                candidate,
                currentPrice,
                targetPrice,
                monthlyCurrent,
                monthlyTarget,
                monthlySavings
        )));
        recommendation.setCurrentMonthlyCost(monthlyCurrent);
        recommendation.setEstimatedMonthlyCost(monthlyTarget);
        recommendation.setEstimatedMonthlySavings(monthlySavings);
        recommendation.setEstimatedAnnualSavings(
                monthlySavings.multiply(BigDecimal.valueOf(12)).setScale(2, RoundingMode.HALF_UP)
        );
        double minCoverage = Math.min(cpu.coveragePercent(), memory.coveragePercent());
        recommendation.setConfidenceScore(
                BigDecimal.valueOf(0.55 + 0.20 * minCoverage / 100.0)
                        .setScale(2, RoundingMode.HALF_UP)
        );

        String environment = resource.getEnvironment();
        boolean production = environment != null
                && (environment.equalsIgnoreCase("production")
                || environment.equalsIgnoreCase("prod"));
        boolean unknownEnvironment = environment == null || environment.isBlank();
        boolean terraformManaged = Boolean.TRUE.equals(resource.getTerraformManaged());
        String riskLevel = production || unknownEnvironment
                ? "HIGH"
                : isLowRiskEnvironment(environment) && !terraformManaged ? "LOW" : "MEDIUM";
        recommendation.setRiskLevel(riskLevel);
        recommendation.setEnvironment(environment);
        recommendation.setProductionDependency(production);
        recommendation.setTerraformManaged(resource.getTerraformManaged());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        recommendation.setReasoning(reasoning(
                snapshot,
                candidate,
                cpu,
                memory,
                monthlyCurrent,
                monthlyTarget,
                monthlySavings,
                currentPrice.currency(),
                riskLevel,
                recommendation.getConfidenceScore()
        ));
        recommendation.setStatus("PENDING");
        recommendation.setGeneratedBy("RULE_ENGINE");
        recommendation.setCreatedAt(now);
        recommendation.setUpdatedAt(now);
        return recommendation;
    }

    private Map<String, Object> currentConfiguration(
            Ec2InstanceSnapshot snapshot,
            Candidate candidate,
            Ec2OnDemandPricingService.PriceQuote price,
            BigDecimal monthlyCost
    ) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("instanceType", snapshot.instanceType());
        value.put("architecture", snapshot.architecture());
        value.put("amiId", snapshot.amiId());
        value.put("platformDetails", snapshot.platformDetails());
        value.put("tenancy", snapshot.tenancy());
        value.put("virtualizationType", snapshot.virtualizationType());
        value.put("region", snapshot.region());
        value.put("vCpuCount", candidate.currentVcpus());
        value.put("memoryGiB", candidate.currentMemoryGiB());
        value.put("pricingCurrency", price.currency());
        value.put("estimatedHourlyCost", price.hourlyRate());
        value.put("estimatedMonthlyCost", monthlyCost);
        value.put("pricingBasis", "Linux / shared tenancy / On-Demand / 730 hours per month");
        value.put("currentPriceEffectiveDate", price.effectiveDate());
        value.put("pricingFetchedAt", price.fetchedAt());
        return value;
    }

    private Map<String, Object> recommendedConfiguration(
            Ec2InstanceSnapshot snapshot,
            Candidate candidate,
            Ec2OnDemandPricingService.PriceQuote currentPrice,
            Ec2OnDemandPricingService.PriceQuote targetPrice,
            BigDecimal monthlyCurrent,
            BigDecimal monthlyTarget,
            BigDecimal monthlySavings
    ) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("instanceType", candidate.instanceType());
        value.put("architecture", snapshot.architecture());
        value.put("region", snapshot.region());
        value.put("vCpuCount", candidate.vcpus());
        value.put("memoryGiB", candidate.memoryGiB());
        value.put("projectedCpuP95Percent", candidate.projectedCpuP95());
        value.put("projectedCpuP99Percent", candidate.projectedCpuP99());
        value.put("projectedMemoryP95Percent", candidate.projectedMemoryP95());
        value.put("projectedMemoryP99Percent", candidate.projectedMemoryP99());
        value.put("currentMonthlyCost", monthlyCurrent);
        value.put("estimatedMonthlyCost", monthlyTarget);
        value.put("estimatedMonthlySavings", monthlySavings);
        value.put("estimatedAnnualSavings", monthlySavings.multiply(BigDecimal.valueOf(12))
                .setScale(2, RoundingMode.HALF_UP));
        value.put("pricingCurrency", currentPrice.currency());
        value.put("pricingSource", "AWS Price List Query API");
        value.put("currentHourlyRate", currentPrice.hourlyRate());
        value.put("recommendedHourlyRate", targetPrice.hourlyRate());
        value.put("hoursPerMonth", HOURS_PER_MONTH);
        value.put("pricingBasis", "Linux / shared tenancy / On-Demand");
        value.put("currentPriceEffectiveDate", currentPrice.effectiveDate());
        value.put("recommendedPriceEffectiveDate", targetPrice.effectiveDate());
        value.put("pricingFetchedAt", targetPrice.fetchedAt());
        value.put("excludedFromEstimate", List.of(
                "EBS and instance-store charges",
                "Data transfer",
                "Taxes, credits, and billing adjustments",
                "Reserved Instances and Savings Plans",
                "Spot prices",
                "Application latency and workload-specific performance"
        ));
        value.put("action", "advisory_review_only");
        return value;
    }

    private String reasoning(
            Ec2InstanceSnapshot snapshot,
            Candidate candidate,
            MetricQualityResponse cpu,
            MetricQualityResponse memory,
            BigDecimal monthlyCurrent,
            BigDecimal monthlyTarget,
            BigDecimal monthlySavings,
            String currency,
            String riskLevel,
            BigDecimal confidenceScore
    ) {
        String riskExplanation = "HIGH".equals(riskLevel)
                ? "production or unknown environment"
                : "LOW".equals(riskLevel)
                ? "explicit development/test environment and not Terraform-managed"
                : "application behavior or Terraform ownership adds review risk";
        return String.format(Locale.ROOT,
                "Evidence-based observation-window advisory: CPU p95/p99 %.1f%%/%.1f%% "
                        + "(%.1f%% coverage, %d/%d samples); memory p95/p99 %.1f%%/%.1f%% "
                        + "(%.1f%% coverage, %d/%d samples). "
                        + "The same-family %s candidate supports %s and projects CPU p95/p99 "
                        + "%.1f%%/%.1f%% and memory p95/p99 %.1f%%/%.1f%%. "
                        + "The estimate uses public Linux shared-tenancy On-Demand list prices "
                        + "at %s per month for 730 hours: %s %s to %s %s, saving %s %s/month. "
                        + "Confidence is %d%% from the observed coverage; risk is %s because of %s. "
                        + "Storage, network capacity, application latency, discounts, and taxes "
                        + "are not modeled. Review workload behavior before changing the instance.",
                cpu.p95(), cpu.p99(), cpu.coveragePercent(), cpu.actualSampleCount(), cpu.expectedSampleCount(),
                memory.p95(), memory.p99(), memory.coveragePercent(),
                memory.actualSampleCount(), memory.expectedSampleCount(),
                candidate.instanceType(), snapshot.architecture(),
                candidate.projectedCpuP95(), candidate.projectedCpuP99(),
                candidate.projectedMemoryP95(), candidate.projectedMemoryP99(),
                currency, HOURS_PER_MONTH,
                snapshot.instanceType(), currency, candidate.instanceType(), currency,
                monthlySavings, currency,
                confidenceScore.multiply(BigDecimal.valueOf(100)).intValue(),
                riskLevel, riskExplanation
        );
    }

    private void saveMetricEvidence(
            Recommendation recommendation,
            MetricQualityResponse metric,
            String evidenceType,
            String statistic
    ) {
        RecommendationEvidence evidence = new RecommendationEvidence();
        evidence.setRecommendation(recommendation);
        evidence.setEvidenceType(evidenceType);
        evidence.setMetricName(metric.metricName());
        evidence.setMetricValue(metric.p95());
        evidence.setMetricUnit(metric.unit());
        evidence.setObservationStart(metric.observationWindowStart());
        evidence.setObservationEnd(metric.observationWindowEnd());
        evidence.setDescription(String.format(Locale.ROOT,
                "%s p95 was %.1f %s; p99 %.1f %s, with %.1f%% coverage "
                        + "(%d of %d expected samples).",
                metric.metricName(), metric.p95(), metric.unit(),
                metric.p99(), metric.unit(),
                metric.coveragePercent(), metric.actualSampleCount(), metric.expectedSampleCount()
        ));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("availability", metric.availability());
        metadata.put("statistic", statistic);
        metadata.put("average", metric.average());
        metadata.put("p95", metric.p95());
        metadata.put("p99", metric.p99());
        metadata.put("peak", metric.peak());
        metadata.put("coveragePercent", metric.coveragePercent());
        metadata.put("expectedSampleCount", metric.expectedSampleCount());
        metadata.put("actualSampleCount", metric.actualSampleCount());
        metadata.put("latestSampleTimestamp", metric.latestSampleTimestamp());
        metadata.put("stale", metric.stale());
        evidence.setMetadata(toJson(metadata));
        evidence.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        recommendationEvidenceRepository.save(evidence);
    }

    private boolean hasActionableRecommendationOrRetireLegacy(UUID resourceId) {
        boolean actionable = false;
        for (Recommendation existing : recommendationRepository.findByResource_Id(resourceId)) {
            if (!"RIGHTSIZE_EC2".equals(existing.getRecommendationType())
                    || isTerminal(existing.getStatus())) {
                continue;
            }
            if (hasTargetAndSavings(existing)) {
                actionable = true;
            } else if ("PENDING".equalsIgnoreCase(existing.getStatus())) {
                existing.setStatus("SUPERSEDED");
                existing.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
                recommendationRepository.save(existing);
            } else {
                actionable = true;
            }
        }
        return actionable;
    }

    private boolean hasTargetAndSavings(Recommendation recommendation) {
        try {
            JsonNode config = objectMapper.readTree(recommendation.getRecommendedConfiguration());
            return config.path("instanceType").isTextual()
                    && recommendation.getEstimatedMonthlySavings() != null
                    && recommendation.getEstimatedMonthlySavings().signum() > 0;
        } catch (Exception exception) {
            return false;
        }
    }

    private boolean isTerminal(String status) {
        return status != null && (status.equalsIgnoreCase("REJECTED")
                || status.equalsIgnoreCase("SUPERSEDED")
                || status.equalsIgnoreCase("COMPLETED")
                || status.equalsIgnoreCase("APPLIED")
                || status.equalsIgnoreCase("FAILED"));
    }

    private boolean isLowRiskEnvironment(String environment) {
        return environment.equalsIgnoreCase("dev")
                || environment.equalsIgnoreCase("development")
                || environment.equalsIgnoreCase("test")
                || environment.equalsIgnoreCase("sandbox");
    }

    private double round(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Recommendation evidence could not be serialized", exception);
        }
    }

    private record Candidate(
            String instanceType,
            int currentVcpus,
            double currentMemoryGiB,
            int vcpus,
            double memoryGiB,
            double projectedCpuP95,
            double projectedCpuP99,
            double projectedMemoryP95,
            double projectedMemoryP99
    ) {
    }
}
