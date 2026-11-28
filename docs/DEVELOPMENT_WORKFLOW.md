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
| `DB_PASSWORD` | Spring Boot | Resolved by the tracked `spring.datasource.password=${DB_PASSWORD}` setting. The `.env` file is not automatically loaded by Spring; inject/export the variable into the process environment. |
| `SPRING_DATASOURCE_PASSWORD` | Spring Boot | Standard datasource password override. |
| `OPENROUTER_API_KEY` | Python LLM client | Required when importing the FastAPI application. Value is never recorded here. |
| `OPENROUTER_MODEL` | Python LLM client | Required model name. |
| `OPENROUTER_BASE_URL` | Python LLM client | Passed as the OpenAI-compatible provider base URL. |
| `JAVA_BACKEND_URL` | FastAPI chat helper | Defaults to `http://localhost:8080`. |
| `COSTPILOT_BACKEND_URL` | LangGraph flow | Defaults to `http://localhost:8080`; separate from the chat helper variable. |
| `VITE_API_BASE_URL` | Frontend build/dev server | Defaults to `/api`; see the tracked frontend `.env.example`. |

Spring Boot's checked-in `application.properties` contains local connection defaults. Python uses `load_dotenv()` at import time. The root and agent `.env` files are ignored; their configured values were not printed or copied during the audit. AWS SDK profile credentials are external to these variables and were not inspected.

## Local run commands

Start PostgreSQL with a pre-created `costpilot` database and the expected schema, then:

```bash
cd costpilot-backend
./mvnw spring-boot:run
```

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

The frontend's chat URL is hard-coded to `http://localhost:8000`; `VITE_API_BASE_URL` does not configure it.

## Checks

- Backend compilation: `mvn -o -q compile` from `costpilot-backend/` (passed in the audit environment).
- Backend full check: `mvn -q clean verify` (could not finish because Maven Central DNS prevented resolving Surefire dependencies in the audit environment).
- Frontend production build: `npm run build` from `costpilot-frontend ` (passed; Vite emitted a >500 kB JavaScript chunk warning).
- Python syntax: `./.venv/bin/python -m compileall -q app` from `agent-service/` (passed).
- Python pytest: not currently available in the existing `.venv` (`pytest` module absent); the repository's `test_llm.py` is an external-provider manual check.
- No frontend test, lint, or typecheck script is defined.

Do not report a build as a test pass or a passing compile as end-to-end verification. See [Implementation status](IMPLEMENTATION_STATUS.md) for exact command results.

## Repository observations

- Root `README.md` mentions Tailwind, but the checked-in frontend uses `styles.css` and has no Tailwind dependency.
- Its frontend `cd costpilot-frontend` example omits the directory's trailing space.
- The README describes a Postman collection; the checked-in `postman/` tree currently contains only a globals YAML file, and `.postman/` contains a resources YAML file.
- No Docker Compose setup, CI workflow, or database bootstrap script was found.
