package com.costpilot.aws.service;

import com.costpilot.aws.dto.AwsRegionConfigurationResponse;
import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsAccountRegion;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.repository.AwsAccountRegionRepository;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsRegionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsResponse;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.Region;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AwsRegionService {

    private final AwsAccountRepository awsAccountRepository;
    private final AwsEc2ClientFactory awsEc2ClientFactory;
    private final AwsRegionRepository awsRegionRepository;
    private final AwsAccountRegionRepository awsAccountRegionRepository;

    public AwsRegionService(
            AwsAccountRepository awsAccountRepository,
            AwsEc2ClientFactory awsEc2ClientFactory,
            AwsRegionRepository awsRegionRepository,
            AwsAccountRegionRepository awsAccountRegionRepository
    ) {
        this.awsAccountRepository = awsAccountRepository;
        this.awsEc2ClientFactory = awsEc2ClientFactory;
        this.awsRegionRepository = awsRegionRepository;
        this.awsAccountRegionRepository = awsAccountRegionRepository;
    }

    @Transactional(readOnly = true)
    public List<AwsRegionConfigurationResponse> getRegions(UUID awsAccountId) {
        requireAccount(awsAccountId);
        return awsAccountRegionRepository
                .findByAwsAccount_IdOrderByAwsRegion_Code(awsAccountId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public int syncRegions(UUID awsAccountId) {
        AwsAccount account = requireAccount(awsAccountId);
        DescribeRegionsRequest request = DescribeRegionsRequest.builder()
                .allRegions(false)
                .build();

        DescribeRegionsResponse response;
        try (Ec2Client ec2Client = awsEc2ClientFactory.createClient(
                account,
                discoveryEndpointRegion(account)
        )) {
            response = ec2Client.describeRegions(request);
        } catch (Ec2Exception exception) {
            int statusCode = exception.statusCode();
            String errorCode = exception.awsErrorDetails() == null
                    ? null
                    : exception.awsErrorDetails().errorCode();
            if (statusCode == 403
                    || (errorCode != null && errorCode.toLowerCase().contains("accessdenied"))
                    || "UnauthorizedOperation".equals(errorCode)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "AWS denied region discovery for the configured account role"
                );
            }
            throw discoveryFailed();
        } catch (SdkException | IllegalArgumentException | IllegalStateException exception) {
            throw discoveryFailed();
        }

        // Complete discovery before mutating configuration so AWS failures never
        // change an account's existing region choices.
        List<AwsAccountRegion> existingConfigurations = awsAccountRegionRepository
                .findByAwsAccount_IdOrderByAwsRegion_Code(awsAccountId);
        boolean firstDiscovery = existingConfigurations.isEmpty();
        Map<String, AwsAccountRegion> existingByCode = existingConfigurations.stream()
                .filter(configuration -> configuration.getAwsRegion() != null
                        && configuration.getAwsRegion().getCode() != null)
                .collect(Collectors.toMap(
                        configuration -> configuration.getAwsRegion().getCode(),
                        Function.identity(),
                        (first, ignored) -> first
                ));
        Set<String> discoveredCodes = response.regions().stream()
                .map(Region::regionName)
                .filter(code -> code != null && !code.isBlank())
                .collect(Collectors.toSet());

        // A successful AWS response is authoritative for current availability.
        // Retain omitted mappings for recovery, but keep them out of resource sync.
        for (AwsAccountRegion configuration : existingConfigurations) {
            AwsRegion configuredRegion = configuration.getAwsRegion();
            if (configuredRegion != null
                    && configuredRegion.getCode() != null
                    && !discoveredCodes.contains(configuredRegion.getCode())
                    && configuration.isEnabled()) {
                configuration.setEnabled(false);
                awsAccountRegionRepository.save(configuration);
            }
        }

        String defaultRegion = normalizeRegionCode(account.getDefaultRegion());
        int synchronizedCount = 0;
        for (Region discoveredRegion : response.regions()) {
            String regionCode = discoveredRegion.regionName();
            if (regionCode == null || regionCode.isBlank()) {
                continue;
            }

            AwsRegion region = awsRegionRepository.findByCode(regionCode)
                    .orElseGet(() -> {
                        AwsRegion newRegion = new AwsRegion();
                        newRegion.setCode(regionCode);
                        newRegion.setName(regionCode);
                        // Keep the legacy global flag inert; account settings live
                        // in aws_account_regions.
                        newRegion.setActive(false);
                        return newRegion;
                    });
            AwsRegion savedRegion = awsRegionRepository.save(region);

            AwsAccountRegion existingConfiguration = existingByCode.get(regionCode);
            if (existingConfiguration == null) {
                AwsAccountRegion configuration = newAccountRegion(account, savedRegion);
                // Keep first-time inventory small and intentional. Later discoveries
                // also leave newly available regions disabled until explicitly enabled.
                configuration.setEnabled(firstDiscovery
                        && defaultRegion != null
                        && defaultRegion.equalsIgnoreCase(regionCode.trim()));
                awsAccountRegionRepository.save(configuration);
            }
            synchronizedCount++;
        }
        return synchronizedCount;
    }

    @Transactional
    public AwsRegionConfigurationResponse setRegionEnabled(
            UUID awsAccountId,
            String regionCode,
            boolean enabled
    ) {
        requireAccount(awsAccountId);
        AwsAccountRegion configuration = awsAccountRegionRepository
                .findByAwsAccount_IdAndAwsRegion_Code(awsAccountId, regionCode)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Region has not been discovered for this AWS account"
                ));
        configuration.setEnabled(enabled);
        return toResponse(awsAccountRegionRepository.save(configuration));
    }

    private AwsAccountRegion newAccountRegion(AwsAccount account, AwsRegion region) {
        AwsAccountRegion configuration = new AwsAccountRegion();
        configuration.setAwsAccount(account);
        configuration.setAwsRegion(region);
        return configuration;
    }

    private String discoveryEndpointRegion(AwsAccount account) {
        String configuredDefault = normalizeRegionCode(account.getDefaultRegion());
        // EC2's DescribeRegions request is account-scoped through STS, but the API
        // call itself must be sent to an endpoint. Use this account's configured
        // region; retain the historical endpoint only when no default is configured.
        return configuredDefault != null
                ? configuredDefault
                : software.amazon.awssdk.regions.Region.AP_SOUTH_1.id();
    }

    private String normalizeRegionCode(String regionCode) {
        if (regionCode == null || regionCode.isBlank()) {
            return null;
        }
        return regionCode.trim();
    }

    private AwsAccount requireAccount(UUID awsAccountId) {
        if (awsAccountId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AWS account not found");
        }
        return awsAccountRepository.findById(awsAccountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "AWS account not found"
                ));
    }

    private AwsRegionConfigurationResponse toResponse(AwsAccountRegion configuration) {
        AwsRegion region = configuration.getAwsRegion();
        return new AwsRegionConfigurationResponse(
                region.getCode(),
                region.getName(),
                configuration.isEnabled()
        );
    }

    private ResponseStatusException discoveryFailed() {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "AWS region discovery failed for the configured account role"
        );
    }
}
