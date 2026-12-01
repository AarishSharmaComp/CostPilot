# AI Agent Integration

## Runtime flow

The browser uses the shared React API helper and calls Spring Boot only. Spring requires an authenticated `ADMIN` session and CSRF token for these POST routes. It validates the selected account, builds account-scoped context from persisted data, and sends the request to the private FastAPI service with the internal service secret. FastAPI validates that secret and calls OpenRouter through LangChain's OpenAI-compatible client.

```mermaid
flowchart LR
  UI[React UI] -->|same-origin /api, session and CSRF| Spring[Spring Boot]
  Spring -->|private HTTP, shared service secret| Agent[FastAPI agent]
  Agent -->|Chat Completions| OpenRouter[OpenRouter free endpoint]
  Spring --> DB[(PostgreSQL)]
```

The FastAPI service does not fetch billing data from Spring by itself. Chat and analysis receive stored billing rows for the selected account from Spring. Recommendation review receives a compact snapshot of one persisted recommendation and its evidence. It does not receive AWS credentials and cannot execute AWS changes. Review results are returned to the UI and are not persisted or used to change recommendation status.

## Free model policy

The only enabled model is `nvidia/nemotron-3.5-super-vl:free` at `https://openrouter.ai/api/v1`. The model ID is locked in the Python service. A paid model ID or a different API base URL causes service startup to fail rather than silently making a billable request. The free route is rate-limited and can be unavailable; no paid fallback is configured.

OpenRouter's free model page warns against sending confidential or personal data and says model requests may be logged for security and NVIDIA product improvement. Chat and analysis send billing summaries, while recommendation review sends recommendation configuration, evidence, and cost estimates. Use this integration only where that data handling is acceptable; the service does not currently redact customer billing values before inference.

## Product-facing Spring API

| Method | Route | Request | Response |
|---|---|---|---|
| POST | `/api/agent/chat` | `{ "message": "...", "accountId": "<uuid>" }` | `{ "response": "..." }` |
| POST | `/api/agent/analyze` | `{ "question": "...", "accountId": "<uuid>" }` | `{ "analysis": "..." }` |
| POST | `/api/agent/validate-recommendation` | `{ "recommendationId": "<uuid>", "accountId": "<uuid>" }` | A typed advisory review with status, reasoning, missing evidence, confidence adjustment, suggested action, and safety concerns. |

Spring loads billing records itself and checks that a recommendation belongs to the selected account. The browser cannot submit arbitrary billing context or arbitrary recommendation content to the internal service.

## Internal FastAPI API

All `/api/agent/*` routes require `X-CostPilot-Agent-Secret` and are intended to be called only by Spring. FastAPI accepts account-scoped billing context on `/chat` and `/analyze`; `/validate-recommendation` accepts the server-built recommendation snapshot. `/health` is public and reports only liveness, the fixed model ID, and whether an API key is configured.

The OpenRouter API key is required for inference but not for importing the FastAPI app or answering `/health`. If it is missing, agent routes return `503` with a safe configuration message. OpenRouter HTTP, rate-limit, and provider errors are logged by sanitized category; prompt text, request headers, key material, and upstream response bodies are not logged or forwarded to the browser.

## Configuration

Copy `agent-service/.env.example` to `agent-service/.env` for local development and set `OPENROUTER_API_KEY` there, or inject it through the agent process environment. `.env` is ignored by Git. Keep the key on the Python service only; never add it to JavaScript, a `VITE_*` variable, source control, logs, or API responses. `OPENROUTER_MODEL` must remain exactly `nvidia/nemotron-3.5-super-vl:free`; `OPENROUTER_BASE_URL` must remain `https://openrouter.ai/api/v1`.

Set `COSTPILOT_AGENT_SERVICE_SECRET` in the process environment for both Spring Boot and FastAPI. Use the same randomly generated value for both services, with at least 32 bytes. The secret is not stored in this repository or in `.env`. For local development, inject it into both IDE run configurations or export it in the environment used to launch both services.

For this workspace, the one-time generated local value is stored in the owner-readable file `/private/tmp/costpilot-agent-env.sh`, outside the repository. Run `source /private/tmp/costpilot-agent-env.sh` in each terminal before starting Spring Boot or FastAPI. Sourcing the same file gives both processes the same environment variable without adding it to project files.

Spring properties:

- `COSTPILOT_AGENT_URL` — FastAPI base URL; defaults to `http://localhost:8000` locally. In deployment, use the private service URL.
- `COSTPILOT_AGENT_SERVICE_SECRET` — required internal header secret. The `prod` Spring profile requires it at startup.
- `COSTPILOT_AGENT_CONNECT_TIMEOUT` — connection timeout, default `3s`.
- `COSTPILOT_AGENT_READ_TIMEOUT` — response timeout, default `120s`.

If the internal secret is absent, Spring refuses to call FastAPI and FastAPI rejects internal routes. FastAPI returns `401` for a missing header, `403` for a wrong secret, and `503` if its internal secret is not configured. Spring maps upstream failures and invalid responses to a generic `503` without forwarding provider details.

Keep FastAPI private to the application network in production and use TLS between services when traffic leaves a trusted host or private network. Do not add browser-to-FastAPI CORS access; all browser requests should pass through Spring.

## Local startup

1. Start PostgreSQL with the pre-created `costpilot` database and expected schema.
2. Start FastAPI from `agent-service/` with the OpenRouter key and shared internal secret in its process environment.
3. Start Spring Boot with the same `COSTPILOT_AGENT_SERVICE_SECRET` and `COSTPILOT_AGENT_URL=http://localhost:8000`.
4. Start Vite from the quoted `costpilot-frontend ` directory. Its `/api` proxy targets Spring on port 8080.

`GET http://localhost:8000/health` confirms the agent is running and reports whether inference is configured. It does not send a model request. No live OpenRouter request is part of application startup.

## Current limits

The backend grants business API access to `ADMIN` users only. `AccountUser` membership permissions are not yet enforced, so an administrator can select any existing CostPilot account. Agent requests use that selected account's stored billing records. Multi-turn conversation history, streaming responses, saved LLM review history, automatic run events, and recommendation approval/status changes are not implemented.
