# Architecture

## Runtime shape

```mermaid
flowchart LR
  UI[React/Vite browser UI] -->|/api through Vite proxy| API[Spring Boot API]
  API --> DB[(PostgreSQL)]
  API --> CE[AWS Cost Explorer]
  API --> EC2[AWS EC2]
  API --> CW[AWS CloudWatch]
  API --> CT[AWS CloudTrail]
  API -->|private request with shared secret| Agent[FastAPI agent]
  Agent -->|Chat Completions, free model ID| LLM[OpenRouter]
```

The diagram shows code-level connections. A successful live OpenRouter or AWS request has not been made. Spring is the only service that accesses AWS, and the browser reaches the agent only through Spring.

## Spring Boot layers

The backend uses controller → service → repository → entity layering. DTOs sit between controllers and JPA entities. Main packages are `aws`, `cost`, `dashboard`, `recommendation`, and `auth`.

- Controllers define REST mappings under `/api`.
- Services perform account CRUD, AWS SDK calls, synchronization, analytics, and recommendation generation.
- Spring Data repositories provide persistence and derived queries.
- JPA entities define the expected PostgreSQL tables. `spring.jpa.hibernate.ddl-auto=validate` checks tables at startup; it does not create them.
- Scheduling is enabled. `CostSyncScheduler` starts after 60 seconds and repeats with a six-hour fixed delay.

`auth` implements session login/logout, CSRF tokens, and an `ADMIN` role gate for business APIs. `AccountUser` membership permissions are not yet used for account-level authorization.

## AWS access

`AwsConfig` creates a `ProfileCredentialsProvider` for a fixed profile name `costpilot`. EC2 and CloudWatch singleton clients are configured for `ap-south-1`; Cost Explorer uses `us-east-1`. A regional client factory creates EC2, CloudWatch, and CloudTrail clients for the selected region. Although AWS account records include a role ARN and STS is a declared dependency, no `AssumeRole` call uses that ARN. The account ID is used for database association and resource ARN construction, not to select AWS credentials.

## Data flows

### Cost

The scheduler and `POST /api/aws/costs/sync/{accountId}` call Cost Explorer for daily costs grouped by service and record type. The service replaces aggregate rows for a date range, then query services calculate summaries, gross usage, service totals, and daily trends from stored rows. Cost records produced by the sync are aggregate rows and are not linked to resource entities. The UI's resource-cost mapping therefore has no resource-linked records from this sync path.

### Resources and metrics

Region sync persists enabled regions. Account resource sync paginates EC2 `DescribeInstances` by active region, upserts resources, replaces tags, and looks up CloudTrail termination events over a 90-day window to mark known instances terminated. CPU metric sync reads seven days of five-minute `AWS/EC2 CPUUtilization` points and persists them. The UI's resource sync does not invoke this metric-sync endpoint.

### Recommendations

Manual generation reads running EC2 resources and the previous seven days of stored CPU points. Instances with average CPU below 20% and no existing non-rejected rightsizing item receive a `PENDING` recommendation and one CPU evidence row. No cost target or savings calculation is made; monetary fields are zero. Status APIs are read-only.

### Agent

Spring's `/api/agent/chat` and `/api/agent/analyze` routes load stored costs for the selected account and pass only those billing records to FastAPI. The analysis route runs the single-node LangGraph flow; chat separately summarizes the supplied records and invokes the LLM. Recommendation review loads one persisted recommendation and its evidence, confirms it belongs to the selected account, and sends a compact snapshot for review. The validated result is returned to the UI but is not persisted or used to change a recommendation. The only configured model is `nvidia/nemotron-3.5-super-vl:free`; a paid model or alternate base URL is rejected. Missing OpenRouter keys do not prevent FastAPI health from starting, but inference endpoints return `503`.

## Frontend

The SPA is concentrated in `costpilot-frontend /src/main.jsx`, with request helpers in `src/api.js` and CSS in `src/styles.css`. The helper uses `VITE_API_BASE_URL` (default `/api`) for chat, account analysis, and recommendation review through Spring. The Agent Activity page runs an account-scoped analysis, and the recommendation drawer can request an advisory LLM review. Forecast, approvals, Terraform actions, audit history, and agent-run history still have placeholders or unsupported actions; see [Implementation status](IMPLEMENTATION_STATUS.md).

## Architectural constraints and risks

- Business APIs require an authenticated administrator and CSRF for state-changing requests. Account membership permissions are not enforced.
- AWS identity is a single fixed local profile; per-account role assumption is absent.
- Cost analytics and dashboard queries are global, while resources and recommendations can be account-scoped.
- The API, DB, AWS clients, and LLM are tightly coupled to local configuration and external availability; consistent health/error reporting is absent.
- There is no migration history or automated integration-test infrastructure in the repository.
