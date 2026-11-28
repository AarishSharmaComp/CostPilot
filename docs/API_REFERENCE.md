# API reference

The Java API defaults to `http://localhost:8080`. The Vite development proxy sends browser `/api` requests there. All Spring routes currently permit anonymous access; no authentication or authorization is configured.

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
| POST | `/api/aws/regions/sync` | Sync regions enabled for the configured AWS profile. |
| POST | `/api/aws/accounts/{accountId}/sync` | Sync EC2 inventory and CloudTrail lifecycle evidence for a database account UUID. |

The stored account `roleArn` does not currently affect AWS credentials.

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
| GET | `/api/aws/costs` | List stored cost records across accounts. |
| GET | `/api/aws/costs/account/{accountId}` | List cost rows for account UUID. |
| GET | `/api/aws/costs/summary` | Global gross, credits, tax, net, currency and row count. |
| GET | `/api/aws/costs/service-breakdown` | Global positive Usage totals grouped by service. |
| GET | `/api/aws/costs/trend?days=30` | Daily gross Usage series; `days` accepts 7, 30, or 90. |
| GET | `/api/aws/costs/trend?currentMonth=true` | Current-month daily gross Usage series. |
| GET | `/api/aws/costs/monthly-usage` | Current calendar month's positive Usage sum. |
| GET | `/api/aws/costs/gross-usage?days=30` | Positive Usage sum for 7, 30, or 90 days. |
| GET | `/api/aws/costs/recent` | Live Cost Explorer recent costs grouped by service (string rows). |
| GET | `/api/aws/costs/forecast` | Live actual month-to-date, remaining forecast, projected total, and a hard-coded USD currency. |
| GET | `/api/dashboard` | Global dashboard aggregation; savings values are currently zero. |

Trend/summary routes do not accept an account UUID. Cost Explorer sync does not filter results to the requested account.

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

## Python agent API

The FastAPI service defaults to `http://localhost:8000`; these routes are not proxied by Vite or Spring.

| Method | Route | Behavior |
|---|---|---|
| GET | `/health` | Agent liveness. |
| POST | `/api/agent/analyze` | LangGraph billing analysis; request `{ "question": "..." }`, response `{ "analysis": "..." }`. |
| POST | `/api/agent/chat` | Billing-summary chat; request `{ "message": "..." }`, response `{ "response": "..." }`. |
| POST | `/api/agent/validate-recommendation` | LLM-based validation of a supplied recommendation object. |

The frontend uses only `/api/agent/chat`, with a hard-coded localhost URL. The agent's graph reads `COSTPILOT_BACKEND_URL`; the main chat helper reads `JAVA_BACKEND_URL`, so backend URL configuration is split.

## Error and verification notes

There is no global Spring exception handler or uniform error schema. Several service errors are plain `RuntimeException`/`IllegalArgumentException`; the agent generally maps failures to HTTP 502, and chat can return an exception string. Routes are documented from controller mappings and have not been exercised over HTTP in this audit.
