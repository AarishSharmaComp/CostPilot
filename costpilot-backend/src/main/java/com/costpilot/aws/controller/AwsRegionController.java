package com.costpilot.aws.controller;

import com.costpilot.aws.dto.AwsRegionConfigurationRequest;
import com.costpilot.aws.dto.AwsRegionConfigurationResponse;
import com.costpilot.aws.service.AwsRegionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/aws/regions")
public class AwsRegionController {

    private final AwsRegionService awsRegionService;

    public AwsRegionController(AwsRegionService awsRegionService) {
        this.awsRegionService = awsRegionService;
    }

    @GetMapping
    public List<AwsRegionConfigurationResponse> getRegions(
            @RequestParam UUID accountId
    ) {
        return awsRegionService.getRegions(accountId);
    }

    @PostMapping("/sync")
    public String syncRegions(@RequestParam UUID accountId) {

        int synchronizedCount =
                awsRegionService.syncRegions(accountId);

        return "Synchronized " + synchronizedCount + " AWS regions";
    }

    @PutMapping("/{regionCode}")
    public AwsRegionConfigurationResponse setRegionEnabled(
            @RequestParam UUID accountId,
            @PathVariable String regionCode,
            @Valid @RequestBody AwsRegionConfigurationRequest request
    ) {
        return awsRegionService.setRegionEnabled(
                accountId,
                regionCode,
                request.enabled()
        );
    }
}
