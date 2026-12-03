# Implementation status and audit findings

Audit snapshot: 2026-12-03. Milestone 2 metric coverage and quality code was updated in the working tree; recommendation approval and EC2 resize execution have now been added. “Implemented” means code exists; it does not imply successful live integration.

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
| Cost synchronization | PARTIALLY IMPLEMENTED | Daily service/record-type data is filtered by the selected AWS account ID using `LINKED_ACCOUNT`, saved against that CostPilot account, and selected-account aggregate rows are replaced atomically. Sync follows Cost Explorer pagination. Manual/frontend sync does not trigger cost sync; no separate organization-wide aggregate scope exists; filtered attribution has not been verified against live AWS. Recent-cost and forecast reads also apply the account filter. |
| Cost records | IMPLEMENTED BUT NOT VERIFIED | `CostRecord` and repository persist daily aggregate costs. The sync does not populate resource, region, usage quantity, or blended cost fields. |
| Gross/net cost calculations | PARTIALLY IMPLEMENTED | Gross usage, credits, tax, adjustments, and net are calculated in Java and Python. The calculations operate over all stored accounts/records and choose one currency; correctness against AWS billing data is unverified. |
| Summaries and service breakdown | PARTIALLY IMPLEMENTED | Summary and service-breakdown APIs exist, but both aggregate all stored records, not a selected account or an explicit period. |
| Trends/time filtering | IMPLEMENTED BUT NOT VERIFIED | Daily trend supports 7/30/90 days and current month; gross usage accepts only 7/30/90 days. There is no arbitrary date interval or account filter on these routes. |
| Dashboard API | PARTIALLY IMPLEMENTED | Returns monthly usage, resource count, trends, and service totals; potential and realized savings are hard-coded to zero. It aggregates globally. |
| Region discovery | IMPLEMENTED BUT NOT VERIFIED | EC2 `DescribeRegions` sync saves active regions using the fixed profile. |
| EC2 discovery and tags | IMPLEMENTED BUT NOT VERIFIED | Regional `DescribeInstances` paginator, resource upsert, and tag persistence exist. No live AWS check was run; resource environment is not populated, and tags are not included in the resource response DTO. |
| EC2 metadata enhancement in current working tree | IMPLEMENTED BUT NOT LIVE-VERIFIED | `Ec2InstanceSnapshot` stores versioned instance compatibility metadata, and `AwsResourceSyncService` merges the snapshot and `ec2Specifications` into existing JSON metadata. Missing instance types do not trigger a lookup; existing specifications are retained. No database migration was added. |
| CloudTrail lifecycle reconciliation | IMPLEMENTED BUT NOT VERIFIED | Paginates 90 days of successful `TerminateInstances` history and marks matching stored resources terminated after account/region/time checks. It is not tested against real event payloads or a live account. |
| CloudWatch metrics | IMPLEMENTED BUT NOT VERIFIED | Sync collects a configurable five-minute window: 14 days by default and 2 hours under the `demo` profile. It gathers CPU, network, instance-store disk, instance-level EBS, and available CWAgent `mem_used_percent` metrics. A quality endpoint reports expected/actual samples, coverage, latest timestamp, stale state, average, nearest-rank p95/p99, peak, and missing/incomplete status without converting absent samples to zero. Existing sample values are refreshed when AWS returns a revision; without a database uniqueness constraint, concurrent syncs can still race. |
| Recommendation generation | IMPLEMENTED BUT NOT LIVE-VERIFIED | Deterministic EC2 right-sizing checks use compatible type specifications, recent CPU and memory coverage, and public On-Demand pricing to persist source/target configuration and savings assumptions. |
| Confidence and risk | IMPLEMENTED BUT NOT LIVE-VERIFIED | Confidence is derived from CPU and memory coverage. Risk reflects production/unknown environment and Terraform status; resource environment population from AWS tags remains incomplete. |
| Recommendation statuses | IMPLEMENTED BUT NOT VERIFIED | Pending recommendations can be approved or rejected. Resize actions progress through queued, preflight, stop, modify, start, success, and failure states; terminal results update recommendation status. |
| Recommendation evidence | IMPLEMENTED BUT NOT LIVE-VERIFIED | CPU and memory quality evidence, coverage, observation interval, and sample metadata are persisted for rule-engine recommendations. |
| Recommendation APIs | IMPLEMENTED BUT NOT VERIFIED | List, account/resource/status filters, evidence, generation, approval, rejection, and action-progress endpoints exist. Business routes require an authenticated ADMIN session and CSRF for writes. |
| FastAPI service and LangGraph | IMPLEMENTED BUT NOT LIVE-VERIFIED | Health, account analysis, chat, and recommendation-review routes exist. The graph is a single node; local syntax and service tests are reported below. |
| LLM provider | IMPLEMENTED AND LIVE SMOKE-VERIFIED | `ChatOpenAI` targets `nvidia/nemotron-3.5-super-vl:free` at the OpenRouter base URL. The API key check returned HTTP 200, and the FastAPI chat route returned a response from a fixed prompt. Full Spring/browser/database integration remains unverified. |
| Agent/backend communication | IMPLEMENTED BUT NOT LIVE-VERIFIED | Spring proxies chat, account analysis, and recommendation review to FastAPI using a shared internal secret. Billing is selected-account scoped; recommendation ownership is checked before review. |
| Agent recommendation review | IMPLEMENTED BUT NOT LIVE-VERIFIED | Spring loads a stored recommendation and its evidence, FastAPI requests JSON output and validates it with Pydantic, and the UI displays the advisory result. It does not persist reviews or alter recommendation state. |
| Agent service packaging | IMPLEMENTED BUT NOT LIVE-VERIFIED | Python source and requirements are no longer hidden by a catch-all ignore rule; `.env`, virtual environments, and generated files remain ignored. |
| Frontend production build | IMPLEMENTED AND VERIFIED | `npm run build` completed. Vite warned the minified JS chunk exceeds 500 kB. |
| Frontend dashboard/resources/recommendations | IMPLEMENTED BUT NOT VERIFIED | Main data reads call Spring endpoints. No browser/API end-to-end check was run; resource costs and metrics are not reliably populated by current sync flows. |
| Frontend chat and analysis | IMPLEMENTED BUT NOT LIVE-VERIFIED | Chat and account analysis use the shared Spring API helper. The Agent Activity page submits account-scoped analysis, and the recommendation drawer displays a requestable advisory review. |
| Forecast view | PARTIALLY IMPLEMENTED | Backend forecast exists and is loaded for Dashboard, but Forecast page references an out-of-scope `costTrend` variable and has placeholder budget/forecast elements. |
| Recommendation approvals and EC2 resize | IMPLEMENTED BUT NOT LIVE-VERIFIED | Durable decision/action persistence, admin-only approve/reject routes, tag-gated EC2 stop/change/start worker, fresh-metric and instance-state preflight, and UI confirmation/progress are implemented. Resource details also offer compatible same-family manual sizing (smaller or larger), explicit impact confirmation, queued progress, and audit events. AWS write permissions and live resize behavior were not exercised. |
| Audit history | IMPLEMENTED BUT NOT LIVE-VERIFIED | Account-scoped API and UI show AWS sync results, generated recommendations, approval/rejection decisions, and resize-worker phase changes. Rows snapshot actor, account/resource, action/result, summary, region, related IDs, and UTC time. The page supports search, category/result filters, and refresh; retention and agent-run history are not implemented. |
| Terraform actions and agent runs | NOT IMPLEMENTED | Terraform plan/apply and agent-run history remain unavailable. Terraform-managed instances are blocked from direct EC2 resize. |
| Authentication/authorization | PARTIALLY IMPLEMENTED | Session login, CSRF protection, and an `ADMIN` gate protect business APIs, including the agent routes. `AccountUser` membership permissions are not enforced, so account-level access remains broader than intended. |

## Verification baseline

| Check | Command | Result |
|---|---|---|
| Backend compile | `mvn -o -q compile` (from `costpilot-backend/`) | PASS. Offline compile completed with exit code 0. |
| Milestone 2 source compile | `./mvnw -o -q compile` (from `costpilot-backend/`) | PASS on 2026-12-02 after metric collection and quality changes. |
| Backend test-source compilation | `./mvnw -o -q test-compile` (from `costpilot-backend/`) | PASS on 2026-12-02, including the new metric and snapshot tests. |
| Metric/Milestone 1 focused tests | `./mvnw -q -Dtest=CloudWatchMetricServiceTest,MetricObservationQualityServiceTest,Ec2InstanceSnapshotTest,AwsResourceSyncServiceTest test` | BLOCKED before tests ran. Surefire 3.5.6 dependencies were missing locally; retry outside the sandbox failed because Maven Central DNS was unavailable. |
| Backend full test suite | Not run; the focused test goal failed during Surefire dependency resolution. | BLOCKED by the same unavailable Surefire dependencies; tests did not execute. |
| Agent Java test compilation | `mvn -o -q test-compile` (from `costpilot-backend/`) | PASS. New agent service/client tests compile. |
| Agent Java tests | `mvn -q -Dtest=AgentServiceClientTest,AgentChatServiceTest,AgentAnalysisServiceTest,AgentRecommendationReviewServiceTest test` | BLOCKED before test execution: Maven Central hostname resolution failed, so the missing Surefire dependencies could not be downloaded. Test sources compile successfully. |
| Backend full verification | `mvn -q clean verify` | BLOCKED at Surefire dependency resolution: Maven Central hostname could not be resolved. Compilation ran before the test plugin failure; tests did not execute. |
| Initial backend test attempt | `./mvnw test` | BLOCKED when Maven could not write its artifact tracking file under the user Maven cache. Retrying outside the sandbox still failed on Maven Central DNS. |
| Frontend build | `npm run build` (from `costpilot-frontend `) | PASS after agent UI wiring. Vite produced `dist`; minified JS chunk is 617.44 kB and triggers the 500 kB warning. |
| Resize workflow backend compile | `./mvnw -o -q compile` (from `costpilot-backend/`) | PASS on 2026-12-03 after adding live target size, family, architecture, and virtualization checks before stop. |
| Resize workflow test-source compilation | `./mvnw -o -q test-compile` (from `costpilot-backend/`) | PASS on 2026-12-03, including `RecommendationDecisionServiceTest`. |
| Approval service unit test | `./mvnw -o -q -Dtest=RecommendationDecisionServiceTest test` (from `costpilot-backend/`) | BLOCKED before test execution: Surefire 3.5.6 runtime artifacts are missing in the local cache and offline mode cannot download them. No test ran. |
| Resize workflow frontend build | `npm run build` (from `costpilot-frontend `) | PASS on 2026-12-03. Vite emitted a 631.95 kB minified JS chunk and the existing 500 kB size warning. |
| Two-hour demo-window compile | `./mvnw -o -q compile` and `./mvnw -o -q test-compile` | PASS on 2026-12-03. The demo profile uses a two-hour window; production retains the 14-day default. The two-hour window assertion compiles, but runtime Java tests remain blocked by missing Surefire artifacts. |
| Updated frontend build | `npm run build` (from `costpilot-frontend `) | PASS on 2026-12-03. Vite emitted a 631.97 kB minified JS chunk and the existing 500 kB size warning. |
| Local demo restart | `DOMAIN=localhost docker compose -f compose.yaml -f compose.local.yaml up --build --force-recreate --no-deps -d backend frontend` | PASS on 2026-12-03. Backend health returned `CostPilot backend is running`; frontend returned HTTP 200. |
| Diff whitespace check | `git diff --check` | PASS on 2026-12-03. |
| Frontend tests | No command configured | NOT AVAILABLE. `package.json` has no test script. |
| Python syntax | `./.venv/bin/python -m compileall -q app` (from `agent-service/`) | PASS. |
| Python agent tests | `./.venv/bin/python -m unittest discover -s tests -v` | PASS. 21 mocked/local tests passed. |
| Free-model configuration | `./.venv/bin/python -m app.llm --diagnose-config` | PASS. Safe diagnostic confirmed the configured model is the exact `:free` ID and the OpenRouter base URL is exact; no key value was printed. |
| OpenRouter key check | `./.venv/bin/python -m app.llm --test-openrouter-auth` | PASS. OpenRouter returned HTTP 200; the key value and response body were not printed. |
| Live integration checks | Fixed-prompt `POST /api/agent/chat` through FastAPI with empty billing records | PASS. FastAPI returned HTTP 200 and nonempty model text. Spring/browser/database and AWS end-to-end checks remain unverified. |

No feature has been marked end-to-end verified. Compile and bundle success verify buildability only.

## Risks and technical debt

### High priority

- **Account-level authorization:** business APIs, including agent routes, require an authenticated `ADMIN` session and CSRF for writes. `AccountUser` membership permissions are not enforced, so an administrator can access any stored account.
- **Cost attribution:** current Cost Explorer usage, forecast, and persisted daily-sync requests filter by the selected AWS account ID. Mocked tests cover request scope, and persistence-owner tests cover the daily sync; live AWS attribution remains unverified. The recent-cost route still reads one response page, and no separate organization-wide aggregate scope exists.
- **Tracked database credential configuration:** `application.properties` references `${DB_PASSWORD}` rather than embedding its value. Spring imports the ignored repository-root `.env` for local runs from `costpilot-backend/`; Compose passes root `.env` values as process environment. No credential-shaped AWS/OpenRouter key or private-key material is stored in tracked files; values were never printed.
- **Schema lifecycle:** JPA is set to `validate` in the production profile. V2 and V3 add account-region and resize-action tables, but no migration creates the base application schema; an empty production database still needs a prepared base schema. The single-admin demo profile uses Hibernate schema updates and is not a production migration strategy.

### Data correctness and reliability

- The daily Cost Explorer sync follows `nextPageToken`; the separate recent-cost route reads one page. Analytics are account-scoped in current routes, and resource-linked cost records are not produced.
- Resource sync and cost sync execute remote calls inside `@Transactional` methods. Manual and scheduled sync can overlap; cost rows have no matching uniqueness constraint.
- Cost scheduler processes every stored account without checking status. Frontend “Sync AWS” runs region/resource sync only, not cost or metric sync.
- CloudWatch metric sync is manual, checks duplicates with a read-before-write query, and skips existing values even if AWS revises a datapoint. Resource sync does not trigger it. The memory query requires `cloudwatch:ListMetrics` to discover the existing CWAgent dimension set.
- EC2 resource data does not populate `environment`; the legacy `/api/aws/resources/ec2` service hard-codes a database UUID.
- Resource sync resets Terraform fields to false/null on each refresh. Current local EC2 snapshot/specification metadata merges with the existing JSON document and is not overwritten by an empty object.
- Recommendation evidence says one hour while its timestamps cover seven days. Static low risk/false production dependency and zero savings can imply certainty or savings not supported by data.
- Java Cost Explorer actual-cost service prints period totals to stdout. Agent handlers currently log sanitized failure categories and return generic client errors; continue avoiding prompts, keys, and upstream response bodies in logs.

### API, frontend, and agent

- Missing global exception mapping causes inconsistent errors (for example, missing-account and invalid-days exceptions are not normalized).
- Dashboard and cost routes do not consistently honor the selected account; the region selector is UI state and is not sent to the API.
- Forecast page references `costTrend` without receiving or defining it, so navigating there can throw at render time.
- The browser now calls agent routes through Spring; Spring-to-FastAPI uses a shared secret. FastAPI has no per-user rate limiting or conversation history.
- The agent is locked to the free model ID. The free provider's data handling and request limits remain operational constraints; inference sends selected-account billing summaries and recommendation details.
- A failed resize is never retried automatically. After checking the real EC2 state in AWS, sync the account, generate a fresh recommendation, and explicitly approve again if a new change is still appropriate.
- Python recommendation validation accepts only internal authenticated requests, but the LLM output is advisory and is not persisted. Pydantic validates the response shape; review quality is not independently proven.
- Java agent-service and Python agent tests cover selected request/auth/error paths. Broader integration coverage and CI are still absent.

## Working-tree context

The earlier 2026-11-28 audit recorded local EC2 specification work in `AwsResourceSyncService`, `CostRecordRepository`, and `Ec2InstanceSpecificationService`; preserve and review that historical work separately.

At the start of the 2026-12-01 agent implementation, the Spring chat controller/service/client, their tests, `AwsEc2ClientFactory` and its tests, and `docs/DEVELOPMENT_WORKFLOW.md` already had user changes. Those changes were preserved. This implementation adds the Spring analysis and review routes, connects the UI, locks the Python client to the free model, and makes the agent source visible to Git while keeping `.env`, `.venv`, and generated files ignored. The existing ignored `agent-service/.env` was changed only to set its model ID to the free variant; no other values were printed or changed.
