# Implementation status and audit findings

Audit snapshot: 2026-11-28. These labels describe the inspected source and the checks listed below. “Implemented” means code exists; it does not imply successful live integration.

## Status meanings

- **IMPLEMENTED AND VERIFIED**: implementation exists and the stated verification passed. This does not imply live AWS verification unless explicitly stated.
- **IMPLEMENTED BUT NOT VERIFIED**: implementation exists, but no successful automated or live functional check was available.
- **PARTIALLY IMPLEMENTED**: some requested behavior exists, with material gaps in scope, wiring, or correctness.
- **IN PROGRESS**: local code indicates unfinished work or a current implementation gap.
- **NOT IMPLEMENTED**: no corresponding working implementation was found.
- **BLOCKED**: verification could not proceed because required tooling or external access was unavailable.

## Feature assessment

| Feature | Status | Code found and assessment |
|---|---|---|
| AWS account CRUD | IMPLEMENTED BUT NOT VERIFIED | REST create/read/update/delete routes and `AwsAccount` persistence exist. No frontend account-management form or account API tests were found. |
| AWS account role integration | NOT IMPLEMENTED | `roleArn` is accepted, stored, and returned. No STS `AssumeRole` call or per-account credential provider uses it. |
| AWS credentials | PARTIALLY IMPLEMENTED | SDK clients use a fixed local profile named `costpilot`. This is not an IAM-role deployment flow and is not selectable per database account. |
| Cost Explorer API integration | IMPLEMENTED BUT NOT VERIFIED | Calls exist for recent usage, actual month-to-date, forecast, and sync. No live AWS call was made. |
| Cost synchronization | PARTIALLY IMPLEMENTED | Daily service/record-type data is saved and prior aggregate rows are deleted before re-sync. The request is not filtered to the stored account, response pagination is not handled, and manual/frontend sync does not trigger costs. |
| Cost records | IMPLEMENTED BUT NOT VERIFIED | `CostRecord` and repository persist daily aggregate costs. The sync does not populate resource, region, usage quantity, or blended cost fields. |
| Gross/net cost calculations | PARTIALLY IMPLEMENTED | Gross usage, credits, tax, adjustments, and net are calculated in Java and Python. The calculations operate over all stored accounts/records and choose one currency; correctness against AWS billing data is unverified. |
| Summaries and service breakdown | PARTIALLY IMPLEMENTED | Summary and service-breakdown APIs exist, but both aggregate all stored records, not a selected account or an explicit period. |
| Trends/time filtering | IMPLEMENTED BUT NOT VERIFIED | Daily trend supports 7/30/90 days and current month; gross usage accepts only 7/30/90 days. There is no arbitrary date interval or account filter on these routes. |
| Dashboard API | PARTIALLY IMPLEMENTED | Returns monthly usage, resource count, trends, and service totals; potential and realized savings are hard-coded to zero. It aggregates globally. |
| Region discovery | IMPLEMENTED BUT NOT VERIFIED | EC2 `DescribeRegions` sync saves active regions using the fixed profile. |
| EC2 discovery and tags | IMPLEMENTED BUT NOT VERIFIED | Regional `DescribeInstances` paginator, resource upsert, and tag persistence exist. No live AWS check was run; resource environment is not populated, and tags are not included in the resource response DTO. |
| EC2 metadata enhancement in current working tree | IN PROGRESS | Pre-existing edits add `DescribeInstanceTypes` lookup and JSON metadata writes. The same sync method later resets metadata to `{}`, discarding the new specifications before save. The edits were preserved. |
| CloudTrail lifecycle reconciliation | IMPLEMENTED BUT NOT VERIFIED | Paginates 90 days of successful `TerminateInstances` history and marks matching stored resources terminated after account/region/time checks. It is not tested against real event payloads or a live account. |
| CloudWatch metrics | PARTIALLY IMPLEMENTED | A manual endpoint fetches seven days of EC2 CPU average points and persists/deduplicates them. No automatic metric sync, network/memory metrics, refresh/upsert of existing points, or aggregation API exists. |
| Recommendation generation | PARTIALLY IMPLEMENTED | Deterministic CPU rule creates a pending EC2 review item for running instances below 20% average CPU. It has no concrete rightsize target, price/savings estimate, or broader metrics. |
| Confidence and risk | PARTIALLY IMPLEMENTED | Confidence is derived from datapoint count and CPU level. Risk is always `LOW`; production dependency is always false rather than evaluated from evidence. |
| Recommendation statuses | PARTIALLY IMPLEMENTED | `PENDING` is written and list filters exist. There are no approve/reject/status update endpoints, so UI decisions do not persist. |
| Recommendation evidence | IMPLEMENTED BUT NOT VERIFIED | CPU evidence is persisted and readable. Observation values cover seven days while descriptions/metadata refer to one hour. |
| Recommendation APIs | PARTIALLY IMPLEMENTED | List, account/resource/status filters, evidence reads, and generation exist; mutation APIs are absent. |
| FastAPI service and LangGraph | IMPLEMENTED BUT NOT VERIFIED | FastAPI health/analyze/chat/validate routes exist. The graph is a single node and no running-service or end-to-end check was performed. |
| LLM provider | IMPLEMENTED BUT NOT VERIFIED | `ChatOpenAI` is configured with OpenRouter variables. The key is required during module import; no provider request was made. |
| Agent/backend communication | PARTIALLY IMPLEMENTED | Agent fetches `/api/aws/costs`; chat reads billing data and summarizes it. `JAVA_BACKEND_URL` and `COSTPILOT_BACKEND_URL` configure separate code paths, and neither path has account scoping or authentication. |
| Agent recommendation validation | IMPLEMENTED BUT NOT VERIFIED | Payload is sent to an LLM and validated against Pydantic output. It is not persisted or tied to Java recommendation status; no validation tests exist. |
| Frontend production build | IMPLEMENTED AND VERIFIED | `npm run build` completed. Vite warned the minified JS chunk exceeds 500 kB. |
| Frontend dashboard/resources/recommendations | IMPLEMENTED BUT NOT VERIFIED | Main data reads call Spring endpoints. No browser/API end-to-end check was run; resource costs and metrics are not reliably populated by current sync flows. |
| Frontend chat and analysis | PARTIALLY IMPLEMENTED | Chat calls FastAPI, but the URL is hard-coded to localhost port 8000. The dashboard “Run analysis” button only opens the placeholder Agent Activity page; it does not call `/api/agent/analyze`. |
| Forecast view | PARTIALLY IMPLEMENTED | Backend forecast exists and is loaded for Dashboard, but Forecast page references an out-of-scope `costTrend` variable and has placeholder budget/forecast elements. |
| Approvals, Terraform actions, audit log, agent runs | NOT IMPLEMENTED | UI pages exist, but Java APIs/persistence/actions are absent. Approval/reject and Terraform buttons only display unsupported-action messages. |
| Authentication/authorization | NOT IMPLEMENTED | User and membership entities exist, but all backend routes permit anonymous access and there is no auth flow. |

## Verification baseline

| Check | Command | Result |
|---|---|---|
| Backend compile | `mvn -o -q compile` (from `costpilot-backend/`) | PASS. Offline compile completed with exit code 0. |
| Backend full verification | `mvn -q clean verify` | BLOCKED at Surefire dependency resolution: Maven Central hostname could not be resolved. Compilation ran before the test plugin failure; tests did not execute. |
| Initial backend test attempt | `./mvnw test` | BLOCKED when Maven could not write its artifact tracking file under the user Maven cache. Retrying outside the sandbox still failed on Maven Central DNS. |
| Frontend build | `npm run build` (from `costpilot-frontend `) | PASS. Vite produced `dist`; bundle-size warning above 500 kB. |
| Frontend tests | No command configured | NOT AVAILABLE. `package.json` has no test script. |
| Python syntax | `./.venv/bin/python -m compileall -q app` (from `agent-service/`) | PASS. |
| Python tests | `./.venv/bin/python -m pytest -q` | BLOCKED: pytest is not installed in the existing virtual environment. `test_llm.py` is a manual external LLM call, not an automated test, and was not run. |
| Live AWS / database / LLM end-to-end | Not run | NOT VERIFIED. No AWS or LLM requests were made. |

No feature has been marked end-to-end verified. Compile and bundle success verify buildability only.

## Risks and technical debt

### High priority

- **Unauthenticated API:** `SecurityConfig` disables CSRF and allows every request. Account CRUD and AWS sync/generation operations are exposed without identity or authorization.
- **Wrong cross-account association:** account `roleArn` is unused; AWS calls use one fixed `costpilot` profile. Cost Explorer sync does not add an account dimension/filter, then associates returned data with whichever database account triggered the sync. Multiple configured accounts can therefore be represented by duplicated/misattributed billing data.
- **Tracked database credential configuration:** `application.properties` references `${DB_PASSWORD}` rather than embedding its value. Local ignored `.env` files contain configured database and OpenRouter values; Spring does not automatically load the root `.env`. No credential-shaped AWS/OpenRouter key or private-key material was found in tracked files during this scan; values were never printed.
- **Schema lifecycle:** JPA is set to `validate`, but no Flyway migration scripts or schema bootstrap are present. A fresh database will not be initialized by this repository.

### Data correctness and reliability

- Cost Explorer `GetCostAndUsage` sync does not follow `nextPageToken`. Sync and analytics are global in several routes, use only one discovered currency, and resource-linked cost records are not produced.
- Resource sync and cost sync execute remote calls inside `@Transactional` methods. Manual and scheduled sync can overlap; cost rows have no matching uniqueness constraint.
- Cost scheduler processes every stored account without checking status. Frontend “Sync AWS” runs region/resource sync only, not cost or metric sync.
- CloudWatch point sync is manual, checks duplicates with a read-before-write query, and skips existing values even if AWS revises a datapoint. Resource sync does not trigger it.
- EC2 resource data does not populate `environment`; the legacy `/api/aws/resources/ec2` service hard-codes a database UUID.
- Resource sync resets Terraform fields to false/null on each refresh. In the current local edit, newly serialized EC2 specification metadata is overwritten by `setMetadata("{}")` before persistence.
- Recommendation evidence says one hour while its timestamps cover seven days. Static low risk/false production dependency and zero savings can imply certainty or savings not supported by data.
- Java Cost Explorer actual-cost service prints period totals to stdout. Agent handlers also print raw LLM response/error data, and chat can return raw exception messages to callers.

### API, frontend, and agent

- Missing global exception mapping causes inconsistent errors (for example, missing-account and invalid-days exceptions are not normalized).
- Dashboard and cost routes do not consistently honor the selected account; the region selector is UI state and is not sent to the API.
- Forecast page references `costTrend` without receiving or defining it, so navigating there can throw at render time.
- Chat hard-codes `http://localhost:8000`; the agent's CORS list covers localhost development origins only. Backend and agent APIs have no auth or rate limiting.
- Python agent has separate backend URL variables for graph and chat; its module imports LLM configuration at startup, so missing LLM values can prevent even `/health` from starting.
- Recommendation validation forwards arbitrary request payloads to an external LLM; payload size is not bounded by its model schema.
- Only one Spring `contextLoads` test exists. There are no service, controller, repository, AWS-mock, agent, or frontend tests. CI is absent.

## Local changes preserved during this audit

At the start of the audit, these were already modified/untracked and remain user-owned work:

- `costpilot-backend/src/main/java/com/costpilot/aws/service/AwsResourceSyncService.java` (modified)
- `costpilot-backend/src/main/java/com/costpilot/cost/repository/CostRecordRepository.java` (modified)
- `costpilot-backend/src/main/java/com/costpilot/aws/service/Ec2InstanceSpecificationService.java` (untracked)

No application code, credentials, schema, IAM policy, AWS resource, or existing user modification was changed by the audit.
