package com.costpilot.aws.service;

import com.costpilot.aws.entity.AwsAccount;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeInstanceTypesRequest;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
public class Ec2InstanceSpecificationService {

    private final AwsEc2ClientFactory awsEc2ClientFactory;

    private final ConcurrentMap<String, InstanceTypeInfo> cache =
            new ConcurrentHashMap<>();

    public Ec2InstanceSpecificationService(
            AwsEc2ClientFactory awsEc2ClientFactory
    ) {
        this.awsEc2ClientFactory = awsEc2ClientFactory;
    }

    public InstanceTypeInfo getInstanceSpecification(
            AwsAccount account,
            String regionCode,
            String instanceType
    ) {

        String cacheKey = account.getId()
                + ":" + regionCode
                + ":" + instanceType;

        return cache.computeIfAbsent(cacheKey, key -> {

            try (Ec2Client ec2Client =
                         awsEc2ClientFactory.createClient(account, regionCode)) {

                DescribeInstanceTypesRequest request =
                        DescribeInstanceTypesRequest.builder()
                                .instanceTypesWithStrings(instanceType)
                                .build();

                List<InstanceTypeInfo> results =
                        ec2Client.describeInstanceTypes(request)
                                .instanceTypes();

                if (results.isEmpty()) {
                    throw new RuntimeException(
                            "No specifications found for " + instanceType
                    );
                }

                return results.get(0);
            }
        });
    }
    public int getVCpuCount(InstanceTypeInfo info) {
    return info.vCpuInfo().defaultVCpus();
}

public double getMemoryInGiB(InstanceTypeInfo info) {
    return info.memoryInfo().sizeInMiB() / 1024.0;
}

public List<String> getSupportedArchitectures(InstanceTypeInfo info) {
    return info.processorInfo().supportedArchitecturesAsStrings();
}

public String getInstanceFamily(InstanceTypeInfo info) {
    return info.instanceType().toString().split("\\.")[0];
}
}
