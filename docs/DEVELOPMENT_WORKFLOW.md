# Development workflow

## Prerequisites found in project configuration

- JDK 26 (declared in `costpilot-backend/pom.xml`), Maven or the checked-in Maven wrapper.
- Node.js/npm for the Vite app.
- PostgreSQL with the schema expected by JPA. No schema migrations are supplied.
- Python and the packages in `agent-service/requirements.txt` for the agent.
- A local AWS profile named `costpilot` for AWS calls. This profile setting is fixed in code.
- OpenRouter model configuration for starting the agent service.

## Environment variables

Do not put values in source control or documentation. The variables referenced by code/configuration are:

| Variable | Consumer | Notes |
|---|---|---|
| `SPRING_DATASOURCE_URL` | Spring Boot | Standard override for the local datasource URL. |
| `SPRING_DATASOURCE_USERNAME` | Spring Boot | Standard datasource username override. |
| `DB_PASSWORD` | Spring Boot | Resolved by `spring.datasource.password=${DB_PASSWORD}`. Spring imports the root `.env` when launched from `costpilot-backend/`; process environment overrides still take precedence. |
| `SPRING_DATASOURCE_PASSWORD` | Spring Boot | Standard datasource password override. |
| `OPENROUTER_API_KEY` | Python LLM client | Required for inference; missing key leaves `/health` available and agent requests return `503`. Never record its value. |
| `OPENROUTER_MODEL` | Python LLM client | Must be exactly `nvidia/nemotron-3.5-super-vl:free`; paid model IDs are rejected. |
| `OPENROUTER_BASE_URL` | Python LLM client | Must be exactly `https://openrouter.ai/api/v1`. |
| `COSTPILOT_AGENT_SERVICE_SECRET` | Spring Boot and FastAPI | Same random value (at least 32 bytes) in ignored root and `agent-service/.env` files, or injected into both process environments. |
| `COSTPILOT_AGENT_URL` | Spring Boot | FastAPI base URL; defaults to `http://localhost:8000`. |
| `COSTPILOT_AGENT_CONNECT_TIMEOUT` | Spring Boot | Internal agent connection timeout; defaults to `3s`. |
| `COSTPILOT_AGENT_READ_TIMEOUT` | Spring Boot | Internal agent response timeout; defaults to `120s`. |
| `VITE_API_BASE_URL` | Frontend build/dev server | Defaults to `/api`; see the tracked frontend `.env.example`. |

Spring Boot imports the root `.env` when launched from `costpilot-backend/`. FastAPI loads `agent-service/.env`; process environment values take precedence for both. For first-time setup, copy `agent-service/.env.example` to `agent-service/.env`, set the OpenRouter key, and place the same random 32+ byte `COSTPILOT_AGENT_SERVICE_SECRET` value in both local `.env` files. Both files are ignored and must not be committed. AWS SDK profile credentials remain external to these variables.

From `agent-service/`, inspect safe OpenRouter configuration metadata with `./.venv/bin/python -m app.llm --diagnose-config`. To make one bounded, non-inference API-key check, run `./.venv/bin/python -m app.llm --test-openrouter-auth`; it reports only the status and a sanitized category/message, never the key or response body.

## Local run commands

For the Docker Compose local demo, start Docker Desktop and run this from the repository root with the ignored `.env` files configured:

```bash
DOMAIN=localhost docker compose -f compose.yaml -f compose.local.yaml up -d db agent backend frontend
```

Open `http://localhost:3000`. The local overlay exposes the frontend and API, uses HTTP-compatible session cookies, and mounts the host AWS profile directory read-only for the `costpilot` profile. Stop the services with `DOMAIN=localhost docker compose -f compose.yaml -f compose.local.yaml stop`; the PostgreSQL volume is retained.

Start PostgreSQL with a pre-created `costpilot` database and the expected schema, then:

```bash
cd costpilot-backend
./mvnw spring-boot:run
```

The scheduled Cost Explorer sync remains enabled by default and first runs one minute after startup. To keep a local backend running without triggering that scheduled AWS call, use `./mvnw spring-boot:run -Dspring-boot.run.arguments=--costpilot.cost-sync.scheduler-enabled=false`. Manual sync endpoints remain available.

In a separate terminal, note the trailing space in the actual frontend directory name:

```bash
cd "costpilot-frontend "
npm install
npm run dev
```

The Vite server uses port 5173 and proxies `/api` to `http://localhost:8080`.

Start the Python service from its own directory so `load_dotenv()` finds its local environment file:

```bash
cd agent-service
python -m venv .venv
./.venv/bin/pip install -r requirements.txt
./.venv/bin/uvicorn app.main:app --reload --port 8000
```

For local runs, put the same `COSTPILOT_AGENT_SERVICE_SECRET` in the root `.env` and `agent-service/.env`; Spring imports the root file when launched from `costpilot-backend/`, and FastAPI loads its own file. The React app calls Spring through `/api`; it does not connect directly to FastAPI. The free model is fixed in the Python service, and application startup does not make a model request.

## Checks

- Backend compilation: `mvn -o -q compile` from `costpilot-backend/` (passed after the agent API changes).
- Backend test compilation: `mvn -o -q test-compile` (passed).
- Milestone 2 backend compile and test-source compile: `./mvnw -o -q compile` and `./mvnw -o -q test-compile` (passed on 2026-12-02).
- Milestone 2 focused tests: `./mvnw -q -Dtest=CloudWatchMetricServiceTest,MetricObservationQualityServiceTest,Ec2InstanceSnapshotTest,AwsResourceSyncServiceTest test` (blocked before execution because Surefire dependencies were missing locally; the network retry outside the sandbox failed at Maven Central DNS).
- Full backend tests were not run because the same Surefire dependencies were unavailable.
- Targeted agent Java tests: `mvn -q -Dtest=AgentServiceClientTest,AgentChatServiceTest,AgentAnalysisServiceTest,AgentRecommendationReviewServiceTest test` (blocked before tests ran because Maven Central hostname resolution failed while downloading Surefire dependencies; test sources compile).
- Frontend production build: `npm run build` from `costpilot-frontend ` (passed; output JS chunk is 617.44 kB and triggers Vite's >500 kB warning).
- Python syntax: `./.venv/bin/python -m compileall -q app` from `agent-service/` (passed).
- Python unit tests: `./.venv/bin/python -m unittest discover -s tests -v` from `agent-service/` (21 mocked/local tests passed).
- OpenRouter authentication check: `./.venv/bin/python -m app.llm --test-openrouter-auth` (PASS, HTTP 200; key and response body not printed).
- FastAPI chat smoke check: an authenticated `/api/agent/chat` request with an empty billing context and fixed prompt returned HTTP 200 with model text. The Spring/browser/database and AWS end-to-end paths remain unverified.
- No frontend test, lint, or typecheck script is defined.

Do not report a build as a test pass or a passing compile as end-to-end verification. See [Implementation status](IMPLEMENTATION_STATUS.md) for exact command results.

## Repository observations

- Root `README.md` mentions Tailwind, but the checked-in frontend uses `styles.css` and has no Tailwind dependency.
- Its frontend `cd costpilot-frontend` example omits the directory's trailing space.
- The README describes a Postman collection; the checked-in `postman/` tree currently contains only a globals YAML file, and `.postman/` contains a resources YAML file.
- `compose.yaml` defines the deployment stack; it requires a configured `DOMAIN` with DNS pointed at the host. No CI workflow or database bootstrap script was found.
