# Database model and configuration

## Connection and schema behavior

The Spring Boot backend uses Spring Data JPA/Hibernate with PostgreSQL. `application.properties` sets a local PostgreSQL URL/database and username, resolves its datasource password from `${DB_PASSWORD}` (value withheld), sets `spring.jpa.hibernate.ddl-auto=validate`, enables SQL logging, and configures Flyway baselining. Spring resolves `DB_PASSWORD` from the process environment; it does not automatically load the repository-root `.env` file. Standard Spring overrides can also be supplied through `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`.

Flyway dependencies and baseline configuration exist. `src/main/resources/db/migration/V2__account_scoped_aws_regions.sql` adds the account-to-region configuration table. There is still no migration that creates the base application schema. Hibernate validates rather than creates tables, so an empty database will not be initialized by this code.

## Entities and relationships

| Table | Entity | Main fields and relationships |
|---|---|---|
| `aws_accounts` | `AwsAccount` | UUID ID, unique AWS account ID, name, optional role ARN/default region, status, last sync, created/updated timestamps. |
| `aws_regions` | `AwsRegion` | Identity ID, unique region code, name, active flag. |
| `aws_account_regions` | `AwsAccountRegion` | UUID ID, required AWS account and region relations, per-account enabled flag; unique account/region pair. |
| `aws_resources` | `AwsResource` | UUID ID; required account relation; optional region relation; AWS resource ID/ARN/name, service/type, environment/status/instance type/AZ, Terraform fields, launch/discovery/update times, JSONB metadata. Unique account/resource ID pair. |
| `resource_tags` | `ResourceTag` | UUID ID, required resource relation, key/value. Unique resource/key pair. |
| `resource_metrics` | `ResourceMetric` | Identity ID, required resource relation, metric name/namespace, timestamp, numeric value, unit/statistic, created time. |
| `cost_records` | `CostRecord` | Identity ID, required account relation, optional resource relation, record type, service/region/usage fields, billing date, usage quantity/unit, unblended/blended costs, currency, created time. |
| `recommendations` | `Recommendation` | UUID ID, account/resource relations, type/title/description, JSON-like current/recommended configurations, cost/savings fields, confidence, risk, environment, production/Terraform flags, reasoning, status/generator, timestamps. |
| `recommendation_evidence` | `RecommendationEvidence` | UUID ID, required recommendation relation, evidence type, metric/value/unit, observation interval, description, JSONB metadata, created time. |
| `users` | `User` | UUID ID, unique email, password hash, names, role, active flag, created/updated instants. No authentication service currently uses it. |
| `account_users` | `AccountUser` | Composite key over user and AWS account, access role and created time. No account membership authorization flow currently uses it. |

Associations are generally `ManyToOne(fetch = LAZY)`. The account-region migration defines its foreign keys, account/region uniqueness, and account lookup index. Other relationships do not have a complete migration-defined index or retention policy in the repository.

### Account-scoped region configuration

`V2__account_scoped_aws_regions.sql` adds `aws_account_regions` without changing or deleting existing account, region, resource, cost, metric, or recommendation rows. `aws_regions` remains the shared catalog used by the existing `aws_resources.region_id` relationship. Its legacy `is_active` values are retained for schema compatibility but are no longer used to choose resource-sync regions.

There is intentionally no data backfill from the old global active flag: it did not identify which account's preference it represented. Each account must run region discovery once. On first discovery, only the account's configured `defaultRegion` is enabled, and only if AWS returns it; all other discovered regions start disabled. If the default is absent or not available, no region is enabled automatically, so the user must enable regions in the account's region settings. On later successful discovery, enabled/disabled choices are preserved for available regions. Existing mappings omitted by AWS are disabled but retained, and remain disabled if AWS returns them again; a user may explicitly enable them. Each discovery response is fully obtained before settings are changed, so an AWS discovery failure leaves saved choices untouched. Resource sync refuses to run for an account with no enabled region configuration.

The migration is additive and expects the pre-existing `aws_accounts` and `aws_regions` tables described above. The live database and Flyway history were not inspected or modified during implementation; validate that production uses the repository's baseline version 1 and has those base tables before deployment. The repository still does not contain a migration to create the base schema from an empty database.

## Repository/query behavior

Spring Data repositories provide account, region, resource, tag, metric, cost, recommendation, evidence, and user access. Cost synchronization deletes aggregate rows (`resource IS NULL`) for an account/date window before inserting fresh records. Resource tag sync deletes and recreates tags per resource. Metric sync queries for an existing resource/name/timestamp/statistic before inserting.

## Risks

- The expected base schema cannot be recreated from source alone; the new V2 migration assumes pre-existing `aws_accounts` and `aws_regions` tables.
- Cost rows have no uniqueness constraint for account/date/service/record type, so overlapping manual/scheduled syncs can race.
- There is no metric uniqueness constraint; read-before-write checks are not atomic.
- No retention or partitioning policy exists for cost or metric history.
- Global analytics read all records; currency is selected from the first available row, so multi-account/multi-currency totals are not safe.
- The `users` and `account_users` schema suggests multi-user access, but endpoint authorization does not use it.
- `spring.jpa.show-sql=true` logs SQL statements in normal application configuration.
