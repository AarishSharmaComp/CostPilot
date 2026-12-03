# Recommended development roadmap

This is an audit-based priority order, not a claim that these items are already planned or approved. Complete each item with focused tests before expanding the feature surface.

## 1. Complete account-level authorization

Session authentication, CSRF protection, and an `ADMIN` gate for business APIs are implemented. Apply `AccountUser` membership checks consistently to account-scoped reads, writes, synchronization, and agent requests before granting access to non-admin roles. Keep upstream exception details out of browser responses.

## 2. Verify AWS account identity and cost attribution

Per-account STS AssumeRole is implemented for AWS clients and has mocked coverage. Verify role trust and permissions against a read-only test account, then filter Cost Explorer by the intended linked account where required. Confirm returned identity and cost totals before using multi-account data in production.

## 3. Establish reproducible database schema and test baseline

Add versioned Flyway migrations for current entities, define constraints/indexes/retention, and validate fresh database startup. Expand repository/service/controller coverage using a test database and AWS SDK mocks. The agent now has mocked Python tests; add frontend checks for API mapping and page rendering and run the full Java test suite in an environment with Maven test dependencies available.

## 4. Correct cost data scope and synchronization

Filter Cost Explorer to the intended linked account, consume all response pages, clarify gross/net metric definitions and credits/adjustment treatment, and make synchronization safe under retry/concurrency. Add account and date filters to summaries and dashboard APIs. Persist resource-level costs only when source data actually supports that linkage; otherwise show no resource-cost claim. Handle currency explicitly.

## 5. Finish resource and metric lifecycle

Metric collection now has a configurable 14-day window, five-minute periods, CloudWatch pagination, coverage/freshness summaries, and CPU, network, instance-store disk, instance-level EBS, and optional CWAgent memory inputs. Remaining work is to connect it to a controlled scheduler or explicit UI action and refresh datapoints when AWS revises them. Preserve Terraform fields during discovery refresh, populate environment from actual tags, include tags in resource DTOs if needed, and verify CloudTrail reconciliation with representative successful and failed events. EC2 snapshot/specification metadata now merges with existing metadata without a schema change.

## 6. Make recommendations evidence-safe and actionable

Keep evidence intervals and sample-coverage rules clear, calculate savings only from defensible prices, and derive risk from available evidence. Persisted approval/resize actions and audit history are now wired; continue validating their safety against representative AWS accounts before expanding automated actions.

## 7. Complete the agent boundary

The first account-scoped integration is now wired: browser requests go through Spring, Spring sends authenticated internal requests to FastAPI, and FastAPI is locked to the free Nemotron model. Chat, billing analysis, and advisory recommendation review are connected in the UI. Remaining work: verify the provider's free-tier data policy is acceptable for the billing context, account for free-tier rate limits, add per-user rate limiting and persistent conversation/run history, and complete a controlled live-provider smoke check when the project owner chooses to do so. The LLM review remains advisory and does not change recommendation state.

## 8. Repair and clarify frontend behavior

Fix the Forecast render-time `costTrend` reference, scope all dashboard/cost requests to the selected account, wire or label region filtering, and synchronize the data the pages display. Keep audit history account-scoped and connected to recorded events. Terraform and run-history actions still need backing APIs. Split the large JavaScript bundle where useful.

## 9. Add CI and correct setup documentation

Create a CI pipeline for backend compile/tests, frontend build/tests, and Python syntax/tests. Fix README framework, Postman, setup-path, and verification claims. Document database bootstrap and required service URLs without storing secrets.
