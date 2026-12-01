# API reference

The Java API defaults to `http://localhost:8080`. The Vite development proxy sends browser `/api` requests there. `/api/health`, CSRF bootstrap, and login are public as documented below; business routes require an authenticated `ADMIN` session. State-changing browser requests require the CSRF header. Account membership authorization is not implemented.

## Health

| Method | Route | Behavior |
|---|---|---|
| GET | `/api/health` | Spring backend liveness response. |

## AWS accounts and regions

| Method | Route | Behavior |
|---|---|---|
| GET | `/api/aws/accounts` | List all configured accounts. |
| GET | `/api/aws/accounts/{id}` | Read account by internal UUID. |
| POST | `/api/aws/accounts` | Create account; requires nonblank `accountId` and `name`; optional `roleArn`, `status`, `defaultRegion`. |
| PUT | `/api/aws/accounts/{id}` | Update account using the create request shape. |
| DELETE | `/api/aws/accounts/{id}` | Delete account. |
| GET | `/api/aws/regions?accountId={uuid}` | List discovered region configuration for one internal AWS account UUID. |
| POST | `/api/aws/regions/sync?accountId={uuid}` | Discover available regions through the selected account's assumed role. On first discovery, only the account's configured `defaultRegion` is enabled when AWS returns it; other regions start disabled. Later discoveries preserve preferences for available regions and disable (but retain) mappings AWS omits. |
| PUT | `/api/aws/regions/{regionCode}?accountId={uuid}` | Set `{ "enabled": true|false }` for one discovered region in the selected account. |
| POST | `/api/aws/accounts/{accountId}/sync` | Sync EC2 inventory and CloudTrail lifecycle evidence for a database account UUID. |

Region listing, discovery, and configuration are account-scoped. Discovery uses the selected account's assumed role and sends `DescribeRegions` to that account's configured `defaultRegion`; if none is configured, the historical `ap-south-1` endpoint is used as a fallback. The fallback is only an API endpoint choice and does not change which regions are enabled. These business endpoints remain ADMIN-only; POST and PUT requests retain the existing CSRF requirement.

AWS clients use the selected account's stored `roleArn` through the existing STS AssumeRole credential provider.

## Resources and metrics

| Method | Route | Behavior |
|---|---|---|
| GET | `/api/aws/resources` | List all persisted resources. |
| GET | `/api/aws/resources/account/{accountId}` | List resources for an internal account UUID. |
| GET | `/api/aws/resources/ec2` | Legacy EC2 response; service code is hard-coded to one internal account UUID. |
| GET | `/api/aws/resources/{resourceId}/metrics` | List stored metrics for resource UUID. |
| GET | `/api/aws/resources/{resourceId}/metrics/{metricName}` | List stored metrics for a name such as `CPUUtilization`. |
| POST | `/api/aws/resources/{resourceId}/metrics/cpu/sync` | Fetch/persist seven days of CPU datapoints for resource UUID. |

## Costs and dashboard

| Method | Route | Behavior |
|---|---|---|
| POST | `/api/aws/costs/sync/{accountId}` | Sync Cost Explorer aggregate records, associated to the internal account UUID. |
| GET | `/api/aws/costs?accountId={uuid}` | List stored cost records for the selected account. |
| GET | `/api/aws/costs/account/{accountId}` | List cost rows for account UUID. |
| GET | `/api/aws/costs/summary?accountId={uuid}` | Selected-account gross, credits, tax, net, currency and row count. |
| GET | `/api/aws/costs/service-breakdown?accountId={uuid}` | Selected-account positive Usage totals grouped by service. |
| GET | `/api/aws/costs/trend?accountId={uuid}&days=30` | Selected-account daily gross Usage series; `days` accepts 7, 30, or 90. |
| GET | `/api/aws/costs/trend?accountId={uuid}&currentMonth=true` | Selected-account current-month daily gross Usage series. |
| GET | `/api/aws/costs/monthly-usage?accountId={uuid}` | Selected-account current-month positive Usage amount and currency. |
| GET | `/api/aws/costs/gross-usage?accountId={uuid}&days=30` | Selected-account positive Usage amount and currency for 7, 30, or 90 days. |
| GET | `/api/aws/costs/recent` | Live Cost Explorer recent costs grouped by service (string rows). |
| GET | `/api/aws/costs/forecast?accountId={uuid}` | Live actual month-to-date, remaining forecast, projected total, and Cost Explorer currency for one account. |
| GET | `/api/dashboard?accountId={uuid}` | Dashboard aggregation for one selected account; savings values are currently zero. |

All dashboard and analytics routes require an account UUID and query rows through the account relationship. A missing account returns 404. Monetary amount endpoints return `{ "amount": ..., "currency": ... }`; they do not assume USD when no currency is present. Analytics return 409 if records for the selected period contain multiple currencies or an amount without a currency. No unscoped global analytics endpoint is exposed.

## Recommendations

| Method | Route | Behavior |
|---|---|---|
| GET | `/api/recommendations` | List all recommendations. |
| GET | `/api/recommendations/account/{accountId}` | Filter by internal account UUID. |
| GET | `/api/recommendations/resource/{resourceId}` | Filter by internal resource UUID. |
| GET | `/api/recommendations/status/{status}` | Filter by exact status value. |
| GET | `/api/recommendations/{recommendationId}/evidence` | List persisted evidence. |
| POST | `/api/recommendations/generate/{accountId}` | Run the EC2 CPU threshold rule and create recommendations. |

No approve, reject, dismiss, or status-update endpoint exists.

## Agent API

The browser calls these Spring Boot routes through the shared `/api` base URL. They require an authenticated `ADMIN` session and the usual CSRF token for POST requests. Spring supplies selected-account data to FastAPI over the private service connection.

| Method | Route | Request | Response |
|---|---|---|---|
| POST | `/api/agent/chat` | `{ "message": "...", "accountId": "<uuid>" }` | `{ "response": "..." }` |
| POST | `/api/agent/analyze` | `{ "question": "...", "accountId": "<uuid>" }` | `{ "analysis": "..." }` |
| POST | `/api/agent/validate-recommendation` | `{ "recommendationId": "<uuid>", "accountId": "<uuid>" }` | `{ "validationStatus": "...", "technicallyValid": false, "confidenceAdjustment": 0.0, "reasoning": "...", "missingEvidence": [], "suggestedAction": "...", "safetyConcerns": [] }` |

The internal FastAPI service defaults to `http://localhost:8000`. Its `/health` route is public. Its `/api/agent/chat`, `/api/agent/analyze`, and `/api/agent/validate-recommendation` routes require the `X-CostPilot-Agent-Secret` header and are not browser APIs. The agent uses only `nvidia/nemotron-3.5-super-vl:free`; see [AI Agent Integration](AI_AGENT_INTEGRATION.md) for configuration and data-handling constraints.

## Error and verification notes

Agent upstream failures are mapped to a generic `503` by Spring. FastAPI uses `503` when OpenRouter is not configured, `502` for model/provider request failures, and `401`/`403` for internal service authentication failures. These routes are documented from the controller mappings; a successful live OpenRouter request has not been made.
