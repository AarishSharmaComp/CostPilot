package com.costpilot.aws.controller;

import com.costpilot.aws.service.AwsRegionService;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/aws/regions")
public class AwsRegionController {

    private final AwsRegionService awsRegionService;

    public AwsRegionController(AwsRegionService awsRegionService) {
        this.awsRegionService = awsRegionService;
    }

    @PostMapping("/sync")
    public String syncRegions(@RequestParam UUID accountId) {

        int synchronizedCount =
                awsRegionService.syncRegions(accountId);

        return "Synchronized " + synchronizedCount + " AWS regions";
    }
}
