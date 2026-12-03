# AWS integration audit

No live AWS calls were made while implementing the approval and resize workflow. This document describes SDK usage found in code and the access it appears to require.

## Identity and account configuration

The account API stores `accountId`, display name, `roleArn`, status, and default region. `AwsEc2ClientFactory` uses the configured role ARN to create STS AssumeRole credentials for EC2, CloudWatch, CloudTrail, and Cost Explorer clients, after validating that the ARN account matches the stored account. The source credentials still come from the literal local profile name `costpilot`; setting `AWS_PROFILE` in the shell does not change that explicit provider. When the source identity is already the configured target role, the factory reuses its source credentials instead of attempting a self-assume.

Account-specific role assumption is implemented in source and covered by mocked tests, but has not been verified against AWS. The source identity is still a local `costpilot` profile. `AwsAccount` stores one AWS account ID and role ARN, but does not distinguish management from member accounts. Cost Explorer requests now filter by that stored ID using `LINKED_ACCOUNT`, so a management role's organization-wide visibility does not make the application attribute other linked accounts' costs to this account. No live AWS verification was performed.

## Service calls found

| AWS service | Code operation | Purpose / status |
|---|---|---|
| EC2 | `DescribeRegions` | Sync enabled regions from the configured identity. |
| EC2 | `DescribeInstances` paginator | Discover instance state, type, AZ, launch time, name tag, and tags for active stored regions. |
| EC2 | `DescribeInstanceTypes` | Fetch CPU/memory/architecture/family metadata for recommendation context and user-selected compatible manual sizes. |
| EC2 | `StopInstances`, `ModifyInstanceAttribute`, `StartInstances` | Execute an explicitly approved instance-type change through the resize worker. The worker waits for stopped/running transitions using `DescribeInstances`. |
| Cost Explorer | `GetCostAndUsage` | Recent-cost route and daily sync grouped by service/record type. Both filter by the selected account's stored AWS ID; daily sync follows pagination tokens, while the recent-cost route currently reads one response page. |
| Cost Explorer | `GetCostForecast` | Current-month remaining forecast filtered by the selected account's stored AWS ID. |
| CloudWatch | `ListMetrics` | Discover the exact dimensions of an existing `CWAgent` `mem_used_percent` metric for the selected EC2 instance; follows pagination. |
| CloudWatch | `GetMetricData` | Configurable observation window (14 days by default; 2 hours in the `demo` profile) of five-minute CPU, network, instance-store disk, instance-level EBS, and available `CWAgent` memory metrics; manually syncable and persisted with pagination. |
| CloudTrail | `LookupEvents` paginator | Query 90 days of `TerminateInstances` history per active region and reconcile known resources. |
| STS | `GetCallerIdentity`, `AssumeRole` | Resolve source identity and assume the stored account role for AWS resource calls. |

The code uses read permissions equivalent to `ec2:DescribeRegions`, `ec2:DescribeInstances`, `ec2:DescribeInstanceTypes`, `ce:GetCostAndUsage`, `ce:GetCostForecast`, `cloudwatch:GetMetricData`, `cloudwatch:ListMetrics`, and `cloudtrail:LookupEvents`. An explicit recommendation approval or manual size request additionally requires `ec2:StopInstances`, `ec2:ModifyInstanceAttribute`, and `ec2:StartInstances`. The intended least-privilege policy scopes these write actions to instance ARNs in the target account and conditions them on `CostPilotResize=true`; describe operations require wildcard resource scope. AWS role configuration is user-managed and live permission behavior has not been verified by CostPilot.

## Sync behavior

- Region sync only records regions AWS reports as enabled.
- Resource sync iterates active stored regions and upserts EC2 instances. Tags are stored separately. CloudTrail marks known records terminated but resource sync does not remove resources absent from the current inventory.
- Cost sync requests daily service/record-type data for a range beginning five months before the current month and ending today (exclusive). This covers five prior complete months plus current month-to-date based on the implemented date expression.
- Each daily sync filters `GetCostAndUsage` by `LINKED_ACCOUNT` equal to the selected `AwsAccount.accountId`. The filter is retained on every pagination request. If AWS rejects the filtered request, sync fails without retrying unfiltered. Persisted records remain attached to the selected CostPilot account.
- Account-scoped requests do not create an organization-wide aggregate. If CostPilot later needs organization totals or charges that are not attributable to one linked account, they require an explicit organization-level account model and separate persistence scope.
- Cost scheduler runs for every database account at startup + 1 minute, then every six hours. It does not filter account status.
- CloudWatch sync is available as a manual endpoint and through the frontend's account-wide sync action. The 14-day/five-minute defaults, minimum coverage, and stale interval are configurable. When AWS returns a revised value for an existing metric/timestamp/statistic, sync updates that stored sample in place and preserves its original creation time. The read-before-write upsert can still race under concurrent syncs because the database has no unique constraint for metric samples.

## AWS integration risks

1. **Role verification:** AssumeRole is implemented but has not been verified against AWS; the bootstrap identity remains the local `costpilot` profile.
2. **Cost attribution:** Current Cost Explorer `GetCostAndUsage` and `GetCostForecast` requests are explicitly filtered by the selected AWS account ID, including when the configured role has management-account visibility. Mocked request tests and persistence-owner tests cover the scope; no live AWS account verified it. The recent-cost route still reads one response page.
3. **Recent-cost paging:** daily cost sync follows `nextPageToken`; the separate recent-cost route currently reads one response page.
4. **Permission uncertainty:** there is no automated permission check. CloudTrail, `DescribeInstanceTypes`, `ListMetrics`, and the resize actions add requirements beyond a basic inventory policy. A missing write permission causes the job to fail; the UI reports the failed phase and advises checking the instance state.
5. **Data staleness:** metrics are not scheduled or included in the resource sync flow; existing metric datapoints are skipped rather than refreshed.
6. **Cost/API exposure:** business Spring endpoints require an `ADMIN` session and writes require CSRF. Account membership checks are not implemented, so administrators can access any stored account.

## Safe development expectations

Use a development instance first and grant resize actions only to instances tagged `CostPilotResize=true`. The workflow blocks known production, Terraform-managed, Auto Scaling, Spot, and non-EBS-root instances, and requires an admin impact confirmation. Manual sizing permits compatible smaller or larger types only within the current family; it does not calculate a price quote or require metric thresholds. Instance-type changes require a stop/start and cause downtime. Verify assumed role identity, role permissions, and Cost Explorer visibility before relying on live behavior. Do not infer that local compilation verifies AWS access.
