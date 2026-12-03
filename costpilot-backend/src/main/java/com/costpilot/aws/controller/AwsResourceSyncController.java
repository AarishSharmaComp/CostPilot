package com.costpilot.aws.controller;

import com.costpilot.aws.service.AwsResourceSyncService;
import com.costpilot.aws.dto.AwsAccountSyncResponse;
import com.costpilot.aws.service.AwsAccountDataSyncService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/aws/accounts")
public class AwsResourceSyncController {

    private final AwsResourceSyncService awsResourceSyncService;
    private final AwsAccountDataSyncService awsAccountDataSyncService;

    public AwsResourceSyncController(
            AwsResourceSyncService awsResourceSyncService,
            AwsAccountDataSyncService awsAccountDataSyncService
    ) {
        this.awsResourceSyncService = awsResourceSyncService;
        this.awsAccountDataSyncService = awsAccountDataSyncService;
    }

    @PostMapping("/{accountId}/sync")
    public String syncAwsResources(
            @PathVariable UUID accountId
    ) {
        int synchronizedCount =
                awsResourceSyncService.syncEc2Resources(accountId);

        return "Synchronized " + synchronizedCount + " AWS resources";
    }

    @PostMapping("/{accountId}/sync-all")
    public AwsAccountSyncResponse syncAccountData(
            @PathVariable UUID accountId,
            Authentication authentication
    ) {
        return awsAccountDataSyncService.sync(
                accountId,
                authentication == null ? "ADMIN" : authentication.getName()
        );
    }
}
