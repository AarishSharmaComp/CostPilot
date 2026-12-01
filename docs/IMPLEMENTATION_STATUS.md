# Implementation status and audit findings

Audit snapshot: 2026-11-28; agent integration updated 2026-12-01. Agent rows and verification below reflect the work completed in this session; unrelated feature assessments remain from the earlier audit. “Implemented” means code exists; it does not imply successful live integration.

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
| AWS account role integration | IMPLEMENTED BUT NOT LIVE-VERIFIED | The regional AWS client factory validates and assumes the stored account role, with a guard for an already-assumed matching source role. Mocked tests cover the provider selection; no live AWS call was made. |
| AWS credentials | PARTIALLY IMPLEMENTED | The source identity uses the fixed local profile named `costpilot`; AWS clients then use the selected account's role ARN. A production credential-chain deployment flow and live role verification remain outstanding. |
| Cost Explorer API integration | IMPLEMENTED BUT NOT VERIFIED | Calls exist for recent usage, actual month-to-date, forecast, and sync. No live AWS call was made. |
| Cost synchronization | PARTIALLY IMPLEMENTED | Daily service/record-type data is saved and selected-account aggregate rows are replaced atomically; sync follows Cost Explorer pagination. The request does not add a `LINKED_ACCOUNT` filter, and manual/frontend sync does not trigger cost sync. Live attribution remains unverified. |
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
| FastAPI service and LangGraph | IMPLEMENTED BUT NOT LIVE-VERIFIED | Health, account analysis, chat, and recommendation-review routes exist. The graph is a single node; local syntax and service tests are reported below. |
| LLM provider | IMPLEMENTED BUT NOT LIVE-VERIFIED | `ChatOpenAI` targets only `nvidia/nemotron-3.5-super-vl:free` at the OpenRouter base URL. Paid model IDs and alternate base URLs are rejected. Missing keys leave health available and cause inference requests to return `503`. No provider request was made. |
| Agent/backend communication | IMPLEMENTED BUT NOT LIVE-VERIFIED | Spring proxies chat, account analysis, and recommendation review to FastAPI using a shared internal secret. Billing is selected-account scoped; recommendation ownership is checked before review. |
| Agent recommendation review | IMPLEMENTED BUT NOT LIVE-VERIFIED | Spring loads a stored recommendation and its evidence, FastAPI requests JSON output and validates it with Pydantic, and the UI displays the advisory result. It does not persist reviews or alter recommendation state. |
| Agent service packaging | IMPLEMENTED BUT NOT LIVE-VERIFIED | Python source and requirements are no longer hidden by a catch-all ignore rule; `.env`, virtual environments, and generated files remain ignored. |
| Frontend production build | IMPLEMENTED AND VERIFIED | `npm run build` completed. Vite warned the minified JS chunk exceeds 500 kB. |
| Frontend dashboard/resources/recommendations | IMPLEMENTED BUT NOT VERIFIED | Main data reads call Spring endpoints. No browser/API end-to-end check was run; resource costs and metrics are not reliably populated by current sync flows. |
| Frontend chat and analysis | IMPLEMENTED BUT NOT LIVE-VERIFIED | Chat and account analysis use the shared Spring API helper. The Agent Activity page submits account-scoped analysis, and the recommendation drawer displays a requestable advisory review. |
| Forecast view | PARTIALLY IMPLEMENTED | Backend forecast exists and is loaded for Dashboard, but Forecast page references an out-of-scope `costTrend` variable and has placeholder budget/forecast elements. |
| Approvals, Terraform actions, audit log, agent runs | NOT IMPLEMENTED | UI pages exist, but Java APIs/persistence/actions are absent. Approval/reject and Terraform buttons only display unsupported-action messages. |
| Authentication/authorization | PARTIALLY IMPLEMENTED | Session login, CSRF protection, and an `ADMIN` gate protect business APIs, including the agent routes. `AccountUser` membership permissions are not enforced, so account-level access remains broader than intended. |

## Verification baseline

| Check | Command | Result |
|---|---|---|
| Backend compile | `mvn -o -q compile` (from `costpilot-backend/`) | PASS. Offline compile completed with exit code 0. |
| Agent Java test compilation | `mvn -o -q test-compile` (from `costpilot-backend/`) | PASS. New agent service/client tests compile. |
| Agent Java tests | `mvn -q -Dtest=AgentServiceClientTest,AgentChatServiceTest,AgentAnalysisServiceTest,AgentRecommendationReviewServiceTest test` | BLOCKED before test execution: Maven Central hostname resolution failed, so the missing Surefire dependencies could not be downloaded. Test sources compile successfully. |
| Backend full verification | `mvn -q clean verify` | BLOCKED at Surefire dependency resolution: Maven Central hostname could not be resolved. Compilation ran before the test plugin failure; tests did not execute. |
| Initial backend test attempt | `./mvnw test` | BLOCKED when Maven could not write its artifact tracking file under the user Maven cache. Retrying outside the sandbox still failed on Maven Central DNS. |
| Frontend build | `npm run build` (from `costpilot-frontend `) | PASS after agent UI wiring. Vite produced `dist`; minified JS chunk is 617.44 kB and triggers the 500 kB warning. |
| Frontend tests | No command configured | NOT AVAILABLE. `package.json` has no test script. |
| Python syntax | `./.venv/bin/python -m compileall -q app` (from `agent-service/`) | PASS. |
| Python agent tests | `./.venv/bin/python -m unittest discover -s tests -v` | PASS. 21 mocked/local tests passed; the manual provider script was not run. |
| Free-model configuration | `./.venv/bin/python -m app.llm --diagnose-config` | PASS. Safe diagnostic confirmed the configured model is the exact `:free` ID and the OpenRouter base URL is exact; no key value was printed. |
| OpenRouter key check | `./.venv/bin/python -m app.llm --test-openrouter-auth` | BLOCKED at DNS resolution both inside and outside the sandbox; the request did not reach OpenRouter. No model inference ran. |
| Live AWS / database / LLM end-to-end | Not run | NOT VERIFIED. No AWS or database integration request succeeded, and no OpenRouter inference request was sent. |

No feature has been marked end-to-end verified. Compile and bundle success verify buildability only.

## Risks and technical debt

### High priority

- **Account-level authorization:** business APIs, including agent routes, require an authenticated `ADMIN` session and CSRF for writes. `AccountUser` membership permissions are not enforced, so an administrator can access any stored account.
- **Cost attribution:** regional AWS clients assume the selected account's `roleArn`, but Cost Explorer requests do not add a `LINKED_ACCOUNT` filter. If the assumed role can see organization-wide cost data, totals could be associated with the selected account without being limited to it; verify against a read-only test organization.
- **Tracked database credential configuration:** `application.properties` references `${DB_PASSWORD}` rather than embedding its value. Local ignored `.env` files contain configured database and OpenRouter values; Spring does not automatically load the root `.env`. No credential-shaped AWS/OpenRouter key or private-key material was found in tracked files during this scan; values were never printed.
- **Schema lifecycle:** JPA is set to `validate`, but no Flyway migration scripts or schema bootstrap are present. A fresh database will not be initialized by this repository.

### Data correctness and reliability

- The daily Cost Explorer sync follows `nextPageToken`; the separate recent-cost route reads one page. Analytics are account-scoped in current routes, and resource-linked cost records are not produced.
- Resource sync and cost sync execute remote calls inside `@Transactional` methods. Manual and scheduled sync can overlap; cost rows have no matching uniqueness constraint.
- Cost scheduler processes every stored account without checking status. Frontend “Sync AWS” runs region/resource sync only, not cost or metric sync.
- CloudWatch point sync is manual, checks duplicates with a read-before-write query, and skips existing values even if AWS revises a datapoint. Resource sync does not trigger it.
- EC2 resource data does not populate `environment`; the legacy `/api/aws/resources/ec2` service hard-codes a database UUID.
- Resource sync resets Terraform fields to false/null on each refresh. In the current local edit, newly serialized EC2 specification metadata is overwritten by `setMetadata("{}")` before persistence.
- Recommendation evidence says one hour while its timestamps cover seven days. Static low risk/false production dependency and zero savings can imply certainty or savings not supported by data.
- Java Cost Explorer actual-cost service prints period totals to stdout. Agent handlers currently log sanitized failure categories and return generic client errors; continue avoiding prompts, keys, and upstream response bodies in logs.

### API, frontend, and agent

- Missing global exception mapping causes inconsistent errors (for example, missing-account and invalid-days exceptions are not normalized).
- Dashboard and cost routes do not consistently honor the selected account; the region selector is UI state and is not sent to the API.
- Forecast page references `costTrend` without receiving or defining it, so navigating there can throw at render time.
- The browser now calls agent routes through Spring; Spring-to-FastAPI uses a shared secret. FastAPI has no per-user rate limiting or conversation history.
- The agent is locked to the free model ID. The free provider's data handling and request limits remain operational constraints; inference sends selected-account billing summaries and recommendation details.
- Python recommendation validation accepts only internal authenticated requests, but the LLM output is advisory and is not persisted. Pydantic validates the response shape; review quality is not independently proven.
- Java agent-service and Python agent tests cover selected request/auth/error paths. Broader integration coverage and CI are still absent.

## Working-tree context

The earlier 2026-11-28 audit recorded local EC2 specification work in `AwsResourceSyncService`, `CostRecordRepository`, and `Ec2InstanceSpecificationService`; preserve and review that historical work separately.

At the start of the 2026-12-01 agent implementation, the Spring chat controller/service/client, their tests, `AwsEc2ClientFactory` and its tests, and `docs/DEVELOPMENT_WORKFLOW.md` already had user changes. Those changes were preserved. This implementation adds the Spring analysis and review routes, connects the UI, locks the Python client to the free model, and makes the agent source visible to Git while keeping `.env`, `.venv`, and generated files ignored. The existing ignored `agent-service/.env` was changed only to set its model ID to the free variant; no other values were printed or changed.
