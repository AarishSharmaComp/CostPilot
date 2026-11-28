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

There is one Spring Boot test class, no frontend test or lint script in `package.json`, no pytest tests/dependency in the checked-in service, no database migration files, and no Docker or CI workflow files in the inspected tree.

## What currently runs in code

- The Spring Boot API exposes health, account CRUD, region and EC2 synchronization, cost analytics, dashboard, metric, and recommendation endpoints.
- Cost Explorer aggregate data is persisted in `cost_records`; EC2 inventory, tags, and CloudWatch CPU points have corresponding JPA entities and repositories.
- A scheduled job attempts cost sync for every stored account at startup plus one minute and then every six hours.
- A rule engine can create pending EC2 rightsizing review recommendations using stored CPU measurements.
- The React UI reads several of these APIs and has pages for dashboard, recommendations, resources, a resource detail view, forecast, approvals, Terraform center, agent activity, and audit log.
- FastAPI has health, analysis, chat, and recommendation-validation routes. The LangGraph graph has a single analysis node that fetches cost records from Spring Boot and calls the LLM. The chat route independently fetches billing records and asks the same LLM to answer from a summary.

## Important limits

The source contains functionality, but most application features have not been verified against a running PostgreSQL database, AWS account, or LLM provider. Account role ARNs are stored but AWS clients use a fixed local `costpilot` profile. Cost synchronization is not scoped to the selected linked account. CloudWatch metric sync is a manual endpoint and is not part of the frontend's “Sync AWS” action. Approval mutations, Terraform execution, audit-event APIs, and agent-run history are absent.

The frontend folder is literally named `costpilot-frontend ` with a trailing space. Commands and paths in older README text that use `costpilot-frontend` without the space do not address the checked-in folder.

## Working-tree context

At audit start the working tree already had two modified backend files and one untracked service. These local edits were preserved. The in-progress EC2-specification code and its metadata overwrite issue are recorded in [Implementation status](IMPLEMENTATION_STATUS.md).
