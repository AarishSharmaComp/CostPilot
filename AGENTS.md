# CostPilot repository guidance

CostPilot is an existing application. Preserve its current behavior and read the implementation before changing an area. Audit and documentation work must not alter application behavior, database structure, AWS resources, IAM policies, or credentials.

## Repository map

- `costpilot-backend/`: Spring Boot Java API, AWS SDK integrations, JPA entities and repositories.
- `costpilot-frontend `: React/Vite single-page application. The directory name has a trailing space; quote it in shell commands.
- `agent-service/`: FastAPI service with a one-node LangGraph flow and OpenRouter-backed LLM integration.
- `docs/`: verified project and implementation documentation.

## Working tree and sensitive data

- Check `git status` before edits. Preserve existing staged, unstaged, and untracked changes; do not reset, clean, or overwrite them.
- Never print, copy into documentation, or commit values from `.env`, AWS credential files, tokens, passwords, or API keys. Refer to variable names only.
- Treat AWS calls and the `agent-service/test_llm.py` script as external operations. Do not run them during ordinary builds or tests unless the task explicitly requires live verification.
- Do not infer that an endpoint or feature is complete from a README. Inspect controller, service, repository, and UI wiring.

## Build and verification

- Backend source compile: from `costpilot-backend/`, `mvn -o -q compile` (or `./mvnw compile` where Maven artifacts are available).
- Backend tests: from `costpilot-backend/`, `mvn test` or `./mvnw test`; tests may need PostgreSQL and Maven Central dependencies.
- Frontend production build: from the quoted `costpilot-frontend ` directory, `npm run build`.
- Python syntax check: from `agent-service/`, `python -m compileall -q app`.
- There is no configured frontend test script. `test_llm.py` is a manual live-provider connection check, not an automated pytest test.
- Report the exact commands run and separate compilation/build success from automated tests and end-to-end verification.

## Current audit notes

See [docs/IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) for the audit snapshot and known gaps. In particular, AWS account `roleArn` values are stored but are not used to assume roles, backend routes are currently unauthenticated, and several UI areas are placeholders. The status document also records pre-existing working-tree changes that must be preserved.
