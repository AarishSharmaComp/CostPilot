package com.costpilot.cost.service;

import com.costpilot.aws.entity.AwsAccount;
import com.costpilot.aws.repository.AwsAccountRepository;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        prefix = "costpilot.cost-sync",
        name = "scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class CostSyncScheduler {

    private static final Logger logger =
            LoggerFactory.getLogger(CostSyncScheduler.class);

    private final AwsAccountRepository awsAccountRepository;
    private final CostRecordService costRecordService;

    public CostSyncScheduler(
            AwsAccountRepository awsAccountRepository,
            CostRecordService costRecordService
    ) {
        this.awsAccountRepository = awsAccountRepository;
        this.costRecordService = costRecordService;
    }

    // Run every 6 hours, with the first run 1 minute after startup.
    @Scheduled(
            initialDelay = 60_000,
            fixedDelay = 21_600_000
    )
    public void synchronizeAwsCosts() {

        logger.info("Starting scheduled AWS cost synchronization");

        for (AwsAccount account : awsAccountRepository.findAll()) {

            try {
                int savedCount =
                        costRecordService.syncCosts(account.getId());

                logger.info(
                        "Cost synchronization completed for account {}. Records saved: {}",
                        account.getId(),
                        savedCount
                );

            } catch (Exception exception) {

                logger.error(
                        "Cost synchronization failed for account {}",
                        account.getId(),
                        exception
                );
            }
        }
    }
}
