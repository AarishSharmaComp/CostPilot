# CostPilot public demo deployment

This demo stack runs PostgreSQL, the Spring API, the FastAPI agent, the Vite frontend, and Caddy. Caddy provides HTTPS when the configured domain points to the host. Only the frontend is exposed publicly; the API, database, and agent stay on the Compose network.

## Before starting

1. Use a Linux host with Docker Compose v2 and at least 4 GB RAM.
2. Point a DNS name to the host and allow inbound TCP 80/443 (UDP 443 is optional for HTTP/3).
3. Copy `.env.example` to `.env`. Set a strong `DB_PASSWORD`, a random `COSTPILOT_AGENT_SERVICE_SECRET` of at least 32 characters, and `DOMAIN`. Add `OPENROUTER_API_KEY` to enable AI reviews; the rest of CostPilot works without it.
4. Give the backend a source AWS identity through the host/container credential provider, or inject short-lived AWS credentials into the backend environment. Leave `AWS_PROFILE` empty for those setups. The Compose file passes `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, and `AWS_SESSION_TOKEN` through when supplied. If you use a named AWS profile, mount the host AWS config and credential files read-only into the backend container; setting `AWS_PROFILE` alone does not copy those files into the container. The source identity needs `sts:AssumeRole` for the configured account roles and `pricing:GetProducts` for public EC2 list prices.
5. Each assumed account role needs the EC2 discovery and CloudWatch read permissions used by the app, Cost Explorer read access, and a trust policy for the deployment identity. Cost Explorer queries are filtered to the stored `LINKED_ACCOUNT` ID before saving or forecasting costs.
6. To use guarded EC2 resizing, the role also needs `ec2:StopInstances`, `ec2:ModifyInstanceAttribute`, and `ec2:StartInstances`, restricted to the intended instance ARNs and `CostPilotResize=true`. Keep the write permissions region-wide only if that matches your intended scope; the worker checks the same tag before it acts.

Do not put AWS credentials in the frontend image or commit `.env`.

## Start the demo

```sh
cp .env.example .env
# Edit .env and set the values above.
docker compose up --build -d
```

Create the first administrator once. Replace the email and password with the intended login values; the password must be 12–72 UTF-8 bytes.

```sh
docker compose run --rm --no-deps \
  -e COSTPILOT_BOOTSTRAP_ADMIN_ENABLED=true \
  -e COSTPILOT_BOOTSTRAP_ADMIN_EMAIL=admin@example.com \
  -e COSTPILOT_BOOTSTRAP_ADMIN_PASSWORD='replace-with-a-long-password' \
  backend java -Dspring.main.web-application-type=none -jar /app/costpilot-backend.jar
```

Open `https://$DOMAIN`, sign in, add an AWS account and its role ARN, discover regions, and choose the regions to sync. **Sync AWS** now runs region discovery, EC2 inventory sync, Cost Explorer sync, CloudWatch metric sync for running EC2 instances, and recommendation generation in order. The sync result reports saved rows and partial failures.

The `demo` profile uses a two-hour observation window for testing; production keeps the 14-day default. Recommendations still need CPU and `CWAgent` `mem_used_percent` metrics with at least 90% coverage in the selected window. Install/configure CloudWatch Agent in the AWS account yourself; its EC2 instance-profile role needs `cloudwatch:PutMetricData` and must publish `CWAgent/mem_used_percent` with an `InstanceId` dimension. CostPilot's assumed role needs `cloudwatch:ListMetrics` and `cloudwatch:GetMetricData`. The generation rule skips missing, stale, incomplete, incompatible, unpriced, and burstable instances.

For a resize-flow test in `us-east-1`, use a non-production, On-Demand, EBS-root `m5.xlarge` with the `CostPilotResize=true` tag and a development environment tag. The current same-family rule can then target `m5.large`, which AWS lists as a supported M5 size. Keep it out of Auto Scaling and Terraform management. [AWS M5 size list](https://aws.amazon.com/ec2/instance-types/m5/)

To resize one, open its recommendation, review the current and target types, price assumptions, savings, metrics, and risk, then check the explicit non-production/downtime confirmation and choose **Approve & resize**. Rejection only records the decision. Approval queues a job; the drawer shows its progress and result. Before changing AWS, the worker rechecks the live instance state and type, EBS root, target type capacity and architecture, current metrics, production/Terraform/Auto Scaling tags, and `CostPilotResize=true`. The operation stops and starts the instance, causing downtime; an auto-assigned public IPv4 address may change. Do not approve a resource unless you have confirmed its workload can tolerate that interruption.

## Demo profile and production database

The Compose stack uses Spring's `demo` profile. It disables Flyway and lets Hibernate create/update the demo schema so a clean PostgreSQL volume can start. This is for a single-admin demonstration database. Back up the named `postgres_data` volume before upgrading and do not use this schema mode as a production migration strategy.

For an established production database, run with `SPRING_PROFILES_ACTIVE=prod`, set `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD`, and keep Hibernate validation enabled. The repository has no migration that creates the base schema from empty; V2 and V3 expect the application's base tables. Prepare that schema and apply the migrations before using the production profile.

## Current MVP limits

- There is no scheduled metric sync; ingestion is user-triggered. The demo profile's two-hour history is for exercising the workflow and is too short for production rightsizing decisions.
- Terraform plan/apply and independent audit-log pages are not implemented. Approvals and guarded EC2 resize jobs are implemented; failed jobs are not retried automatically. Check the instance in AWS, run **Sync AWS**, generate a fresh recommendation, and review it again before any new approval.
- Right-sizing currently targets one smaller size in the same EC2 family. It requires Linux/UNIX, default tenancy, HVM, matching architecture, fresh CPU and memory metrics, and a public On-Demand price. Burst families are skipped because CPU-credit charges are not included.
- Prices are USD public list prices at 730 hours/month. Savings Plans, Reserved Instances, credits, taxes, EBS, instance store, data transfer, and application latency are excluded.
- CloudWatch Agent memory coverage is required. Accounts without this metric produce no right-sizing recommendation.
- Business routes require an administrator, but per-user AWS account membership authorization is not implemented. Keep this demo to one trusted administrator and do not invite untrusted users.
- The backend and agent have no separate autoscaling or managed backup configuration in this Compose deployment.
