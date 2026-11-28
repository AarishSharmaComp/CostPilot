package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.entity.AwsRegion;
import com.costpilot.aws.repository.AwsAccountRepository;
import com.costpilot.aws.repository.AwsRegionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeRegionsResponse;
import software.amazon.awssdk.services.ec2.model.Region;

import java.util.List;
import java.util.UUID;

@Service
public class AwsRegionService {

    private final AwsAccountRepository awsAccountRepository;
    private final AwsEc2ClientFactory awsEc2ClientFactory;
    private final AwsRegionRepository awsRegionRepository;

    public AwsRegionService(
            AwsAccountRepository awsAccountRepository,
            AwsEc2ClientFactory awsEc2ClientFactory,
            AwsRegionRepository awsRegionRepository
    ) {
        this.awsAccountRepository = awsAccountRepository;
        this.awsEc2ClientFactory = awsEc2ClientFactory;
        this.awsRegionRepository = awsRegionRepository;
    }

    @Transactional
    public int syncRegions(UUID awsAccountId) {
        AwsAccount account = awsAccountRepository.findById(awsAccountId)
                .orElseThrow(() -> new RuntimeException("AWS account not found"));

        DescribeRegionsRequest request =
                DescribeRegionsRequest.builder()
                        .allRegions(false)
                        .build();

        DescribeRegionsResponse response;
        try (Ec2Client ec2Client = awsEc2ClientFactory.createClient(
                account,
                software.amazon.awssdk.regions.Region.AP_SOUTH_1.id()
        )) {
            response = ec2Client.describeRegions(request);
        }

        int synchronizedCount = 0;

        for (Region awsRegion : response.regions()) {

            String regionCode = awsRegion.regionName();

            AwsRegion region = awsRegionRepository
                    .findByCode(regionCode)
                    .orElseGet(AwsRegion::new);

            region.setCode(regionCode);
            region.setName(regionCode);
            region.setActive(true);

            awsRegionRepository.save(region);

            synchronizedCount++;
        }

        return synchronizedCount;
    }
}
