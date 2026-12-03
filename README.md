<div align="center">

# ✈️ CostPilot

### AWS FinOps platform: cost visibility, resource discovery, rightsizing recommendations, and an account-scoped AI agent

Connects what you **spend** with the **resources** causing it, and tells you what to investigate, with evidence, confidence and risk attached.

![Java](https://img.shields.io/badge/Java-Spring_Boot-6DB33F?logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-Vite_%2B_Tailwind-61DAFB?logo=react&logoColor=black)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Database-4169E1?logo=postgresql&logoColor=white)
![AWS](https://img.shields.io/badge/AWS-Cost_Explorer_%7C_EC2_%7C_CloudWatch-FF9900?logo=amazonaws&logoColor=white)
![Python](https://img.shields.io/badge/AI_agent-FastAPI_%7C_LangGraph-3776AB?logo=python&logoColor=white)
![Status](https://img.shields.io/badge/status-in_active_development-orange)

</div>

<!-- TODO: add a dashboard screenshot or GIF here (docs/images/dashboard.png). Biggest single upgrade to this README. -->

---

## The problem

A cloud bill tells you *what* you spent, not *why*. Say you leave a test EC2 instance running: finding it means checking Cost Explorer, the EC2 console and CloudWatch separately, then deciding what is safe to change. CostPilot pulls those sources into one place and turns them into recommendations a human can act on.

```
Observe  →  Analyze  →  Recommend  →  (Approved) Act  →  Verify
  ✅          ✅           ✅            📋             📋
```

## What's built

| Area | What it does | Status |
|---|---|---|
| **AWS accounts & regions** | Manage connected accounts, sync available regions | 🟡 Implemented, verifying |
| **EC2 discovery** | Discover instances, store state, type, tags and Terraform-related metadata | 🟡 Implemented, verifying |
| **CloudWatch metrics** | Sync 14 days of CPU, network, instance-store disk and instance-level EBS metrics; use existing CWAgent memory metrics when available; expose quality summaries | 🟡 Implemented, verifying |
| **Cost Explorer sync** | Pull cost data per account into PostgreSQL | 🟡 Implemented, verifying |
| **Cost analytics & dashboard APIs** | Aggregate stored costs for the dashboard | 🟡 Implemented |
| **Rightsizing recommendations** | Advisory EC2 same-family sizing using CPU and memory coverage, compatibility checks, AWS On-Demand prices, evidence, confidence and risk | 🟡 Implemented; live AWS behavior remains to be confirmed |
| **Recommendation approvals** | Admin approval or rejection, durable action record, tag-gated EC2 resize, and progress in the recommendation drawer | 🟡 Implemented; live resize remains to be confirmed |
| **React dashboard** | Accounts, costs, resources, metrics, recommendation costs, evidence and status (no mock data) | 🟡 Production bundle builds; hosting remains |
| **AI agent** (Python, FastAPI, LangGraph) | Account-scoped billing chat and analysis; advisory recommendation review with OpenRouter's free Nemotron endpoint | 🟡 Implemented, integration verification in progress |
| **Terraform plan/apply with approval** | Controlled, human-approved changes | 📋 Planned |

✅ verified · 🟡 implemented, end-to-end verification against a live AWS account in progress · 📋 planned, not in code yet

<!-- TODO: once you verify a row against real AWS data, upgrade it to ✅. -->

## Architecture

```mermaid
flowchart LR
    UI[React Dashboard] -->|REST via /api proxy| API[Spring Boot Backend]
    API --> DB[(PostgreSQL)]
    API -->|AWS SDK| CE[Cost Explorer]
    API -->|AWS SDK| EC2[EC2]
    API -->|AWS SDK| CW[CloudWatch]
    API --> REC[Rule-based<br/>Recommendation Engine]
    API -->|private service call| AI[AI Agent<br/>FastAPI + LangGraph]
    AI -->|free model endpoint| OR[OpenRouter<br/>Nemotron 3.5 Super VL]
    AI -.->|planned| TF[Terraform plan / apply<br/>with approval]
```

The agent is read-only: it receives selected-account billing context and recommendation evidence through Spring, and does not access AWS credentials or apply changes. The backend follows a Controller → Service → Repository → PostgreSQL layering.

## Design decisions

- **AWS access stays in the backend.** The frontend never holds credentials; it calls REST endpoints through a single API module (`src/api.js`) and a Vite `/api` proxy.
- **Store, don't just proxy.** Cost and resource data is persisted in PostgreSQL so the app can do historical comparison and keep resource records independent of what AWS returns right now.
- **Rules before AI.** Recommendations come from a deterministic rule engine. The AI agent explains account billing and reviews recommendation evidence; its review is advisory and does not replace the rule engine or change recommendation state.
- **Human-controlled resizing.** CostPilot only changes an EC2 instance after an admin explicitly confirms it is non-production and approves it. The worker rechecks fresh metrics, instance compatibility, production/Terraform/Auto Scaling indicators, and the `CostPilotResize=true` opt-in tag before stop/change/start. Each decision and job status is saved; no live resize has been verified yet.
- **Separate AI service.** The Python agent is isolated from the Java core so each can evolve and deploy independently.
- <!-- TODO: add 1-2 decisions only you can describe, e.g. how repeated cost syncs avoid duplicate records. -->

## Tech stack

| Layer | Technology |
|---|---|
| Frontend | React, Vite, Tailwind CSS |
| Backend | Java, Spring Boot, Spring Web, Spring Data JPA |
| Database | PostgreSQL |
| AWS | AWS SDK for Java: Cost Explorer, EC2, CloudWatch |
| AI | Python, FastAPI, LangGraph, LangChain OpenAI-compatible client, OpenRouter free Nemotron model |
| IaC (planned) | Terraform |
| Tooling | Maven, npm, Postman collections (`.postman/`) |

## API

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/health` | Backend liveness check |
| `GET` | `/api/aws/costs?accountId={uuid}` | List stored cost records for one AWS account |
| `POST` | `/api/aws/costs/sync/{accountId}` | Pull cost data from AWS for an account |

The backend also exposes endpoints for AWS accounts, region sync, resources, CloudWatch metrics, dashboard data, and recommendations with evidence. Import the Postman collection in `.postman/` to explore them.

<!-- TODO: add the exact routes for accounts, resources, metrics, dashboard and recommendations from your controllers, plus one real sample response. -->

## Getting started

**Prerequisites:** JDK (version in `pom.xml`), Maven, Node.js + npm, PostgreSQL, and an AWS profile or IAM role with read access to Cost Explorer, EC2 and CloudWatch.

```bash
# 1. Clone
git clone https://github.com/AarishSharmaComp/CostPilot.git
cd CostPilot

# 2. Database
psql -c "CREATE DATABASE costpilot;"

# 3. Backend (http://localhost:8080)
cd costpilot-backend
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/costpilot
export SPRING_DATASOURCE_USERNAME=your_user
export SPRING_DATASOURCE_PASSWORD=your_password
export AWS_PROFILE=costpilot
./mvnw spring-boot:run

# 4. Frontend (new terminal)
cd costpilot-frontend
npm install
npm run dev
```

```bash
curl http://localhost:8080/api/health
```

> **Cost note:** Cost Explorer API requests are billed per call. Run syncs deliberately, not in a loop.
>
> **Security note:** Never commit credentials. Use an AWS CLI profile or IAM role with only the permissions you need.

For the public demo stack, administrator bootstrap, AWS permissions and server setup, see the [deployment guide](deploy/README.md).

## Known limitations

Being upfront about what is still being verified:

- **Cost accuracy.** Cost Explorer results are still being reconciled with the AWS billing console. Credits, discounts, metric choice (unblended vs net/amortized), date range and billing-data delay can all make the two differ.
- **Terminated instances.** Discovery reflects current EC2 state. Reliably tracking terminated instances needs lifecycle reconciliation (and CloudTrail for history), which is in progress.
- **Right-sizing scope.** The rule uses CPU and CWAgent memory percentiles, and does not model network, storage, application latency, discounts, taxes or workload-specific behavior. Every recommendation remains advisory.
- **Metric availability.** Instances need fresh CPU and CWAgent memory observations with at least 90% coverage over the 14-day window; otherwise they receive no right-sizing recommendation.
- **External model data handling.** The free Nemotron endpoint may log prompts for security and model improvement. Review the provider terms before sending customer billing or recommendation data.
- **No Terraform automation yet.** Human-approved plan/apply is still on the roadmap below.

## Roadmap

- [x] Spring Boot + PostgreSQL foundation, layered architecture
- [x] AWS account, region, EC2 and CloudWatch integrations
- [x] Cost Explorer sync and cost analytics APIs
- [x] Rule-based rightsizing recommendations with evidence, confidence, risk
- [x] Frontend wired to backend (mock data removed)
- [ ] Verify cost totals against the AWS billing console
- [ ] EC2 lifecycle tracking, including terminated instances
- [ ] Green frontend build, Docker Compose for one-command setup
- [ ] GitHub Actions CI (build + test on every push)
- [x] Read-only AI agent: account-scoped billing chat and analysis, plus advisory recommendation review
- [x] Evidence-backed savings estimates, recommendation approval, EC2 resize progress, audit log
- [ ] Policy engine
- [ ] Terraform plan/apply with human approval and post-change verification
- [ ] Deploy to AWS with a live demo

## Disclaimer

CostPilot is an independent project, not an official AWS product. Modifying cloud resources can cause outages, data loss or unexpected charges. Use a test account and review every change before applying it.

---

<div align="center">

Built by [Aarish Sharma](https://github.com/AarishSharmaComp) · [LinkedIn](https://www.linkedin.com/in/aarish-sharma-dev/) · [Portfolio](https://aarishbuilds.vercel.app)

</div>
