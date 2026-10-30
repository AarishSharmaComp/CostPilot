package com.costpilot.aws.service;

import com.costpilot.aws.dto.Ec2InstanceResponse;
import com.costpilot.aws.entity.AwsResource;
import com.costpilot.aws.repository.AwsResourceRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class AwsResourceService {

private final AwsResourceRepository awsResourceRepository;
public AwsResourceService(AwsResourceRepository awsResourceRepository) {
    this.awsResourceRepository = awsResourceRepository;
}
public List<Ec2InstanceResponse> getEc2Instances() {
    UUID awsAccountId = UUID.fromString(
            "72dfdaf4-4e08-4589-bbae-25e02d051475"
    );
    List<AwsResource> resources =
            awsResourceRepository.findByAwsAccount_IdAndServiceNameIgnoreCase(
                    awsAccountId,
                    "EC2"
            );
    return resources.stream()
            .map(resource -> new Ec2InstanceResponse(
                    resource.getResourceId(),
                    resource.getInstanceType(),
                    resource.getStatus(),
                    resource.getAvailabilityZone(),
                    null,
                    null,
                    null,
                    resource.getResourceName()
            ))
            .toList();
}

}