# Database model and configuration

## Connection and schema behavior

The Spring Boot backend uses Spring Data JPA/Hibernate with PostgreSQL. `application.properties` sets a local PostgreSQL URL/database and username, resolves its datasource password from `${DB_PASSWORD}` (value withheld), sets `spring.jpa.hibernate.ddl-auto=validate`, enables SQL logging, and configures Flyway baselining. Spring resolves `DB_PASSWORD` from the process environment; it does not automatically load the repository-root `.env` file. Standard Spring overrides can also be supplied through `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`.

Flyway dependencies and baseline configuration exist, but no migration scripts were found under `src/main/resources/db/migration` or elsewhere in the backend. Hibernate validates rather than creates tables. A database with the expected schema must already exist; an empty database will not be initialized by this code.

## Entities and relationships

| Table | Entity | Main fields and relationships |
|---|---|---|
| `aws_accounts` | `AwsAccount` | UUID ID, unique AWS account ID, name, optional role ARN/default region, status, last sync, created/updated timestamps. |
| `aws_regions` | `AwsRegion` | Identity ID, unique region code, name, active flag. |
| `aws_resources` | `AwsResource` | UUID ID; required account relation; optional region relation; AWS resource ID/ARN/name, service/type, environment/status/instance type/AZ, Terraform fields, launch/discovery/update times, JSONB metadata. Unique account/resource ID pair. |
| `resource_tags` | `ResourceTag` | UUID ID, required resource relation, key/value. Unique resource/key pair. |
| `resource_metrics` | `ResourceMetric` | Identity ID, required resource relation, metric name/namespace, timestamp, numeric value, unit/statistic, created time. |
| `cost_records` | `CostRecord` | Identity ID, required account relation, optional resource relation, record type, service/region/usage fields, billing date, usage quantity/unit, unblended/blended costs, currency, created time. |
| `recommendations` | `Recommendation` | UUID ID, account/resource relations, type/title/description, JSON-like current/recommended configurations, cost/savings fields, confidence, risk, environment, production/Terraform flags, reasoning, status/generator, timestamps. |
| `recommendation_evidence` | `RecommendationEvidence` | UUID ID, required recommendation relation, evidence type, metric/value/unit, observation interval, description, JSONB metadata, created time. |
| `users` | `User` | UUID ID, unique email, password hash, names, role, active flag, created/updated instants. No authentication service currently uses it. |
| `account_users` | `AccountUser` | Composite key over user and AWS account, access role and created time. No account membership authorization flow currently uses it. |

Associations are generally `ManyToOne(fetch = LAZY)`. Explicit uniqueness exists for account/resource IDs and resource tag keys. No schema migration defines foreign-key behavior, indexes, retention, or delete cascades in the repository.

## Repository/query behavior

Spring Data repositories provide account, region, resource, tag, metric, cost, recommendation, evidence, and user access. Cost synchronization deletes aggregate rows (`resource IS NULL`) for an account/date window before inserting fresh records. Resource tag sync deletes and recreates tags per resource. Metric sync queries for an existing resource/name/timestamp/statistic before inserting.

## Risks

- There is no versioned migration history, and the expected schema cannot be recreated from source alone.
- Cost rows have no uniqueness constraint for account/date/service/record type, so overlapping manual/scheduled syncs can race.
- There is no metric uniqueness constraint; read-before-write checks are not atomic.
- No retention or partitioning policy exists for cost or metric history.
- Global analytics read all records; currency is selected from the first available row, so multi-account/multi-currency totals are not safe.
- The `users` and `account_users` schema suggests multi-user access, but endpoint authorization does not use it.
- `spring.jpa.show-sql=true` logs SQL statements in normal application configuration.
