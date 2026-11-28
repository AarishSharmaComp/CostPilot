# AI Agent Integration

## Request flow

The browser calls `POST /api/agent/chat` through the existing Spring API base URL. Spring Security requires an authenticated `ADMIN` session and the existing CSRF header for this POST. Spring validates the selected CostPilot account UUID, loads only that account's stored billing records, and sends a reduced billing context to FastAPI. FastAPI validates the internal service secret before invoking the existing chat prompt and summary calculation. No AWS credentials or resource metadata are sent to the agent.

FastAPI no longer calls Spring billing endpoints itself. The LangGraph analysis route accepts billing context from Spring too. All `/api/agent/*` routes require the internal service secret; `/health` remains public and contains no account data.

## Configuration

Set `COSTPILOT_AGENT_SERVICE_SECRET` in the process environment for both Spring Boot and FastAPI. Use the same randomly generated value for both services; use at least 32 random bytes. Shorter values are rejected. For local development, run `export COSTPILOT_AGENT_SERVICE_SECRET="$(openssl rand -hex 32)"` in the shell that launches both services, or inject the same value into each service's IDE run configuration. Do not add it to tracked files, `.env`, Vite variables, frontend configuration, command output, logs, or API responses. The value is not stored in the repository. The Python service loads its existing ignored local `.env` for LLM configuration, but the internal service secret should stay in the process environment.

Spring properties:

- `COSTPILOT_AGENT_URL` — FastAPI base URL; defaults to `http://localhost:8000` for local development. In deployment, use the private service URL.
- `COSTPILOT_AGENT_SERVICE_SECRET` — required internal header secret. The `prod` Spring profile requires it at startup.
- `COSTPILOT_AGENT_CONNECT_TIMEOUT` — connection timeout, default `3s`.
- `COSTPILOT_AGENT_READ_TIMEOUT` — response timeout, default `120s`.

If the secret is absent, Spring refuses to make the internal call and FastAPI returns `503` for agent routes. FastAPI returns `401` when the header is missing and `403` when it is incorrect. Spring maps upstream auth failures, timeouts, unavailable service, and invalid responses to a generic `503` response without forwarding upstream details.

Keep FastAPI private to the application network in production and use TLS between services when traffic leaves a trusted host or private network. Rotate the shared secret by updating both services together. Do not configure a browser-to-FastAPI CORS route; the browser should use Spring only.

## Local development

The React app continues to use `VITE_API_BASE_URL=/api` and the Vite proxy to Spring on port 8080. Run Spring and FastAPI with `COSTPILOT_AGENT_SERVICE_SECRET` and `COSTPILOT_AGENT_URL` present in their process environments. For separate terminals, inject the same secret through both terminal/IDE environment configurations. Never put the internal secret in a `VITE_*` variable.

## Current limits

The backend currently grants business API access to `ADMIN` users only. Therefore, an authenticated administrator can select any existing CostPilot AWS account; `AccountUser` permissions are not yet enforced. Chat context includes stored billing records for the selected account only. The agent is not allowed to fetch AWS data, access AWS credentials, or execute infrastructure changes.
