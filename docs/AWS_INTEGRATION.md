# AWS integration audit

No AWS calls were made during this audit. This document describes SDK usage found in code and the access it appears to require.

## Identity and account configuration

The account API stores `accountId`, display name, optional `roleArn`, status, and default region. `roleArn` is returned by account API responses. It is not used to create clients or call STS. `AwsConfig` builds `ProfileCredentialsProvider` with the literal profile name `costpilot`; setting `AWS_PROFILE` in the shell does not change that explicit provider. Region-specific clients reuse this provider.

This is a local single-profile integration, not multi-account IAM role integration. Account IDs from the database are not proof that the SDK is operating in that AWS account. Do not treat current account selection as an AWS security boundary.

## Service calls found

| AWS service | Code operation | Purpose / status |
|---|---|---|
| EC2 | `DescribeRegions` | Sync enabled regions from the configured identity. |
| EC2 | `DescribeInstances` paginator | Discover instance state, type, AZ, launch time, name tag, and tags for active stored regions. |
| EC2 | `DescribeInstanceTypes` | Present only in pre-existing uncommitted local edits; fetch CPU/memory/architecture/family metadata. Current sync overwrites the metadata before save. |
| Cost Explorer | `GetCostAndUsage` | Recent-cost route and daily sync grouped by service/record type; no linked-account filter and no response pagination in sync. |
| Cost Explorer | `GetCostForecast` | Current-month remaining forecast. |
| CloudWatch | `GetMetricData` | Seven days of five-minute average EC2 CPU utilization, manually syncable and persisted. |
| CloudTrail | `LookupEvents` paginator | Query 90 days of `TerminateInstances` history per active region and reconcile known resources. |
| STS | Dependency only | No STS client call or role assumption found. |

The code appears to require read permissions equivalent to `ec2:DescribeRegions`, `ec2:DescribeInstances`, `ec2:DescribeInstanceTypes` (for the local edit), `ce:GetCostAndUsage`, `ce:GetCostForecast`, `cloudwatch:GetMetricData`, and `cloudtrail:LookupEvents`. This list is inferred from SDK calls; it is not a reviewed or tested IAM policy. No IAM policy was inspected or changed.

## Sync behavior

- Region sync only records regions AWS reports as enabled.
- Resource sync iterates active stored regions and upserts EC2 instances. Tags are stored separately. CloudTrail marks known records terminated but resource sync does not remove resources absent from the current inventory.
- Cost sync requests daily service/record-type data for a range beginning five months before the current month and ending today (exclusive). This covers five prior complete months plus current month-to-date based on the implemented date expression.
- Cost scheduler runs for every database account at startup + 1 minute, then every six hours. It does not filter account status.
- CloudWatch sync is a separate manual endpoint and is not called by resource sync or the frontend's sync action.

## AWS integration risks

1. **Account mismatch:** one local profile is reused for every stored account; role ARNs are ignored.
2. **Cost attribution:** Cost Explorer results are not filtered by linked account, but are saved against the account whose sync was requested.
3. **Incomplete billing pages:** cost sync does not follow `nextPageToken`.
4. **Permission uncertainty:** there is no least-privilege policy document or automated permission check. CloudTrail and `DescribeInstanceTypes` add requirements beyond the README's basic EC2/Cost Explorer/CloudWatch list.
5. **Data staleness:** metrics are not scheduled or included in the resource sync flow; existing metric datapoints are skipped rather than refreshed.
6. **Cost/API exposure:** all Spring endpoints are currently public, including routes that trigger AWS reads and database writes.

## Safe development expectations

Use read-only test accounts and short-lived role credentials when cross-account access is implemented. Validate account and region identity before persisting results. Do not infer that successful local-profile calls verify role-based account integration.
