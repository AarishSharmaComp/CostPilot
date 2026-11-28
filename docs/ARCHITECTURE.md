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
  UI -->|hard-coded localhost:8000 chat request| Agent[FastAPI agent]
  Agent -->|GET /api/aws/costs| API
  Agent --> LLM[OpenRouter via ChatOpenAI]
```

The diagram shows code-level connections. The repository has not been exercised end-to-end against AWS, PostgreSQL, or OpenRouter. Spring is the only service that accesses AWS. The browser calls the Python service directly only for chat; the Vite proxy routes `/api` to Spring Boot.

## Spring Boot layers

The backend uses controller → service → repository → entity layering. DTOs sit between controllers and JPA entities. Main packages are `aws`, `cost`, `dashboard`, `recommendation`, and `auth`.

- Controllers define REST mappings under `/api`.
- Services perform account CRUD, AWS SDK calls, synchronization, analytics, and recommendation generation.
- Spring Data repositories provide persistence and derived queries.
- JPA entities define the expected PostgreSQL tables. `spring.jpa.hibernate.ddl-auto=validate` checks tables at startup; it does not create them.
- Scheduling is enabled. `CostSyncScheduler` starts after 60 seconds and repeats with a six-hour fixed delay.

`auth` currently contains a `User` entity/repository and account membership entities, but no login, registration, token, authorization, or user/account scoping flow is implemented. `SecurityConfig` disables CSRF and permits every request.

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

The FastAPI application imports the LLM client at module import time. The compiled LangGraph has a single node: fetch all backend cost records, summarize them, call the LLM, and return text. The chat route separately fetches records and calls the LLM. Recommendation validation sends the request payload to the LLM and returns a validated shape; it does not persist the result to a Java recommendation.

## Frontend

The SPA is concentrated in `costpilot-frontend /src/main.jsx`, with request helpers in `src/api.js` and CSS in `src/styles.css`. The helper uses `VITE_API_BASE_URL` (default `/api`). Dashboard, cost, resource, recommendation, and evidence reads are wired to Spring. Chat bypasses the helper and posts to `http://localhost:8000/api/agent/chat`, which is development-only. The dashboard's “Run analysis” action opens the Agent Activity placeholder; it does not call the agent's `/api/agent/analyze` route. Forecast, approvals, Terraform, agent activity, and audit views contain placeholders or unsupported actions; see [Implementation status](IMPLEMENTATION_STATUS.md).

## Architectural constraints and risks

- Every backend endpoint is currently unauthenticated and authorized with `permitAll`.
- AWS identity is a single fixed local profile; per-account role assumption is absent.
- Cost analytics and dashboard queries are global, while resources and recommendations can be account-scoped.
- The API, DB, AWS clients, and LLM are tightly coupled to local configuration and external availability; consistent health/error reporting is absent.
- There is no migration history or automated integration-test infrastructure in the repository.
