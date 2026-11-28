# Recommended development roadmap

This is an audit-based priority order, not a claim that these items are already planned or approved. Complete each item with focused tests before expanding the feature surface.

## 1. Add authentication and authorization

Replace `permitAll` with an explicit identity model and account-level authorization. Protect account CRUD, synchronization, and recommendation generation; enable appropriate CSRF protections for the chosen auth mechanism; avoid returning raw upstream exception text. The existing `users` and `account_users` entities are not an implemented security system.

## 2. Make AWS account identity real

Use per-account role assumption or another explicit credential flow based on the stored role ARN. Validate the assumed account identity before reading or persisting data. Define and test the least-privilege permissions for EC2, Cost Explorer, CloudWatch, and CloudTrail. Do not associate shared-profile billing results with arbitrary account records.

## 3. Establish reproducible database schema and test baseline

Add versioned Flyway migrations for current entities, define constraints/indexes/retention, and validate fresh database startup. Add repository/service/controller tests using a test database and AWS SDK mocks. Add Python tests that do not require a live LLM and frontend checks for API mapping and page rendering.

## 4. Correct cost data scope and synchronization

Filter Cost Explorer to the intended linked account, consume all response pages, clarify gross/net metric definitions and credits/adjustment treatment, and make synchronization safe under retry/concurrency. Add account and date filters to summaries and dashboard APIs. Persist resource-level costs only when source data actually supports that linkage; otherwise show no resource-cost claim. Handle currency explicitly.

## 5. Finish resource and metric lifecycle

Add metric synchronization to a controlled scheduler or explicit UI action, refresh revised datapoints, and define metric pagination/aggregation. Preserve Terraform and metadata fields during discovery refresh. Populate environment from actual tags, include tags in resource DTOs if needed, and verify CloudTrail reconciliation with representative successful and failed events. Fix the local EC2-spec metadata overwrite before treating that enhancement as complete.

## 6. Make recommendations evidence-safe and actionable

Correct the evidence interval descriptions, include a stated sample-coverage rule, add target configuration only when technically supported, and calculate cost/savings only from defensible cost data. Derive risk and production dependence from evidence. Add persisted lifecycle endpoints and audit history before presenting approval actions as operational.

## 7. Complete the agent boundary

Unify backend URL configuration, route frontend chat through deployment configuration, add request limits/timeouts and consistent error handling, and decide which cost/resource data can be sent to an external LLM. Add authentication/rate limits, safe logging, health behavior independent of optional provider readiness, and tests using a stub model/backend.

## 8. Repair and clarify frontend behavior

Fix the Forecast render-time `costTrend` reference, scope all dashboard/cost requests to the selected account, wire or label region filtering, and synchronize the data the pages display. Filter Approvals to appropriate statuses. Keep Terraform, audit, run-history, and savings UI clearly unavailable until backing APIs exist. Split the large JavaScript bundle where useful.

## 9. Add CI and correct setup documentation

Create a CI pipeline for backend compile/tests, frontend build/tests, and Python syntax/tests. Fix README framework, Postman, setup-path, and verification claims. Document database bootstrap and required service URLs without storing secrets.
