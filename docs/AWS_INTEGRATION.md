# AWS integration audit

No AWS calls were made during this audit. This document describes SDK usage found in code and the access it appears to require.

## Identity and account configuration

The account API stores `accountId`, display name, `roleArn`, status, and default region. `AwsEc2ClientFactory` uses the configured role ARN to create STS AssumeRole credentials for EC2, CloudWatch, CloudTrail, and Cost Explorer clients, after validating that the ARN account matches the stored account. The source credentials still come from the literal local profile name `costpilot`; setting `AWS_PROFILE` in the shell does not change that explicit provider. When the source identity is already the configured target role, the factory reuses its source credentials instead of attempting a self-assume.

Account-specific role assumption is implemented in source and covered by mocked tests, but has not been verified against AWS. The source identity is still a local `costpilot` profile. Cost Explorer requests do not add a `LINKED_ACCOUNT` filter, so the returned billing scope depends on the assumed role's Cost Explorer visibility and should be verified before relying on multi-account cost attribution.

## Service calls found

| AWS service | Code operation | Purpose / status |
|---|---|---|
| EC2 | `DescribeRegions` | Sync enabled regions from the configured identity. |
| EC2 | `DescribeInstances` paginator | Discover instance state, type, AZ, launch time, name tag, and tags for active stored regions. |
| EC2 | `DescribeInstanceTypes` | Fetch CPU/memory/architecture/family metadata for recommendation context. |
| Cost Explorer | `GetCostAndUsage` | Recent-cost route and daily sync grouped by service/record type; no explicit linked-account filter. Daily sync follows pagination tokens; the recent-cost route currently reads one response page. |
| Cost Explorer | `GetCostForecast` | Current-month remaining forecast. |
| CloudWatch | `GetMetricData` | Seven days of five-minute average EC2 CPU utilization, manually syncable and persisted. |
| CloudTrail | `LookupEvents` paginator | Query 90 days of `TerminateInstances` history per active region and reconcile known resources. |
| STS | `GetCallerIdentity`, `AssumeRole` | Resolve source identity and assume the stored account role for AWS resource calls. |

The code appears to require read permissions equivalent to `ec2:DescribeRegions`, `ec2:DescribeInstances`, `ec2:DescribeInstanceTypes` (for the local edit), `ce:GetCostAndUsage`, `ce:GetCostForecast`, `cloudwatch:GetMetricData`, and `cloudtrail:LookupEvents`. This list is inferred from SDK calls; it is not a reviewed or tested IAM policy. No IAM policy was inspected or changed.

## Sync behavior

- Region sync only records regions AWS reports as enabled.
- Resource sync iterates active stored regions and upserts EC2 instances. Tags are stored separately. CloudTrail marks known records terminated but resource sync does not remove resources absent from the current inventory.
- Cost sync requests daily service/record-type data for a range beginning five months before the current month and ending today (exclusive). This covers five prior complete months plus current month-to-date based on the implemented date expression.
- Cost scheduler runs for every database account at startup + 1 minute, then every six hours. It does not filter account status.
- CloudWatch sync is a separate manual endpoint and is not called by resource sync or the frontend's sync action.

## AWS integration risks

1. **Role verification:** AssumeRole is implemented but has not been verified against AWS; the bootstrap identity remains the local `costpilot` profile.
2. **Cost attribution:** Cost Explorer results are not explicitly filtered by linked account, but are saved against the account whose sync was requested. Confirm the assumed role sees only intended account data.
3. **Recent-cost paging:** daily cost sync follows `nextPageToken`; the separate recent-cost route currently reads one response page.
4. **Permission uncertainty:** there is no least-privilege policy document or automated permission check. CloudTrail and `DescribeInstanceTypes` add requirements beyond the README's basic EC2/Cost Explorer/CloudWatch list.
5. **Data staleness:** metrics are not scheduled or included in the resource sync flow; existing metric datapoints are skipped rather than refreshed.
6. **Cost/API exposure:** business Spring endpoints require an `ADMIN` session and writes require CSRF. Account membership checks are not implemented, so administrators can access any stored account.

## Safe development expectations

Use read-only test accounts and short-lived role credentials. Verify assumed role identity and Cost Explorer visibility before relying on cost attribution. Do not infer that mocked tests or successful local-profile calls verify live AWS access.
