# CostPilot project overview

Audit snapshot: 2026-11-28. This describes the repository code inspected for this audit, not a claim of live AWS or production verification.

## Purpose

CostPilot is an AWS FinOps application intended to connect billing data, an AWS resource inventory, utilization evidence, and cost optimization recommendations. The current implementation is read-oriented for AWS: it discovers EC2 instances, requests cost and metric data, persists records, and exposes recommendation records. It does not apply infrastructure changes.

## Current technology

| Area | Implementation |
|---|---|
| Backend | Java 26, Spring Boot 4.1.1, Spring MVC, Spring Data JPA, Spring Security |
| Persistence | PostgreSQL, Hibernate validation, Flyway dependency |
| AWS | AWS SDK for Java v2: Cost Explorer, EC2, CloudWatch, CloudTrail, and STS dependency |
| Frontend | React 18, Vite 6, Recharts, lucide-react, handwritten CSS |
| Agent service | Python, FastAPI, LangGraph, LangChain OpenAI-compatible client configured for OpenRouter |
| API tooling | Postman-related resource/global YAML files; no checked-in API collection was found |

## Repository map

```text
.
├── costpilot-backend/
│   └── src/main/java/com/costpilot/
│       ├── auth/             # User entity and repository only
│       ├── aws/              # Account, region, resource, metric and AWS integration code
│       ├── cost/             # Cost records, synchronization, queries and API
│       ├── dashboard/        # Aggregated dashboard API
│       ├── recommendation/   # Rule generation, evidence and read APIs
│       └── config/           # Security configuration
├── costpilot-frontend /      # React/Vite UI; directory name includes a trailing space
│   └── src/                  # Single large application module, API helper, CSS
├── agent-service/
│   ├── app/                  # FastAPI routes, LangGraph, LLM client and validator
│   └── test_llm.py           # Manual external LLM connection check
├── docs/                     # Audit documentation
└── README.md
```

Backend unit and service tests are present, and the agent service has `unittest` coverage with provider calls mocked. The frontend has no configured test or lint script, and the inspected tree has no database migration files, Docker Compose setup, or CI workflow.

## What currently runs in code

- The Spring Boot API exposes health, account CRUD, region and EC2 synchronization, cost analytics, dashboard, metric, and recommendation endpoints.
- Cost Explorer aggregate data is persisted in `cost_records`; EC2 inventory, tags, and CloudWatch CPU, network, disk, instance-level EBS, and optional CWAgent memory points have corresponding JPA entities and repositories. Metric quality summaries are computed from stored observations.
- A scheduled job attempts cost sync for every stored account at startup plus one minute and then every six hours.
- A rule engine can create pending EC2 rightsizing review recommendations using stored CPU measurements.
- The React UI reads several of these APIs and has pages for dashboard, recommendations, resources, a resource detail view, forecast, approvals, Terraform center, agent activity, and audit log.
- FastAPI has health, analysis, chat, and recommendation-validation routes. Spring proxies the browser-facing agent APIs, scopes billing context to the selected account, and sends internal requests to FastAPI. The agent uses only the OpenRouter free model `nvidia/nemotron-3.5-super-vl:free`; recommendation review is advisory and is not persisted.

## Important limits

The source contains functionality, but most application features have not been verified against a live AWS account or LLM provider. AWS clients start from the local `costpilot` profile and assume each account's stored role ARN; live role access is unverified. Cost Explorer requests do not explicitly filter to a linked account, so multi-account billing attribution still needs live validation. CloudWatch metric sync is a manual endpoint and is not part of the frontend's “Sync AWS” action; its focused Java tests are present but could not execute because Surefire dependencies were unavailable. Recommendation approval and audit-event APIs now exist; Terraform execution and agent-run history are absent. Audit history records AWS syncs, generated recommendations, decisions, and resize-job transitions.

The frontend folder is literally named `costpilot-frontend ` with a trailing space. Commands and paths in older README text that use `costpilot-frontend` without the space do not address the checked-in folder.

## Working-tree context

At audit start the working tree already had two modified backend files and one untracked service. These local edits were preserved. The in-progress EC2-specification code and its metadata overwrite issue are recorded in [Implementation status](IMPLEMENTATION_STATUS.md).
