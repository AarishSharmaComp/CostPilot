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
| POST | `/api/agent/email/account/{accountId}` | `{ "sections": ["SPEND", "RESOURCES", "RECOMMENDATIONS"], "instructions": "optional note" }` | Sends the selected account snapshot to the fixed recipient `campusconnektt@gmail.com` through Resend after an explicit dashboard action. |

Spring loads billing records itself and checks that a recommendation belongs to the selected account. The browser cannot submit arbitrary billing context or arbitrary recommendation content to the internal service.

The dashboard's **Email account update** panel sends the selected spend, resource inventory, and/or recommendation sections from CostPilot's stored account data. The recipient is fixed in both the UI and backend; the optional note is entered in the dashboard. Sending is immediate and user initiated; this feature does not monitor a threshold or send automatically. Spring calls Resend directly, and account data for this email is not sent to the OpenRouter model.

## Internal FastAPI API

All `/api/agent/*` routes require `X-CostPilot-Agent-Secret` and are intended to be called only by Spring. FastAPI accepts account-scoped billing context on `/chat` and `/analyze`; `/validate-recommendation` accepts the server-built recommendation snapshot. `/health` is public and reports only liveness, the fixed model ID, and whether an API key is configured.

The OpenRouter API key is required for inference but not for importing the FastAPI app or answering `/health`. If it is missing, agent routes return `503` with a safe configuration message. OpenRouter HTTP, rate-limit, and provider errors are logged by sanitized category; prompt text, request headers, key material, and upstream response bodies are not logged or forwarded to the browser.

## Configuration

Copy `agent-service/.env.example` to `agent-service/.env` for local development and set `OPENROUTER_API_KEY` there, or inject it through the agent process environment. `.env` is ignored by Git. Keep the key on the Python service only; never add it to JavaScript, a `VITE_*` variable, source control, logs, or API responses. `OPENROUTER_MODEL` must remain exactly `nvidia/nemotron-3.5-super-vl:free`; `OPENROUTER_BASE_URL` must remain `https://openrouter.ai/api/v1`.

Set the same randomly generated `COSTPILOT_AGENT_SERVICE_SECRET` (at least 32 bytes) in the repository root `.env` and `agent-service/.env` for local development. Spring loads the root `.env` when started from `costpilot-backend/`; FastAPI loads `agent-service/.env`. Process environment variables take precedence. Both files are ignored by Git. Compose reads the root `.env` and passes the same value to Spring and FastAPI.

Spring properties:

- `COSTPILOT_AGENT_URL` — FastAPI base URL; defaults to `http://localhost:8000` locally. In deployment, use the private service URL.
- `COSTPILOT_AGENT_SERVICE_SECRET` — required internal header secret. The `prod` Spring profile requires it at startup.
- `COSTPILOT_AGENT_CONNECT_TIMEOUT` — connection timeout, default `3s`.
- `COSTPILOT_AGENT_READ_TIMEOUT` — response timeout, default `120s`.
- `COSTPILOT_RESEND_API_KEY` — Resend API key; keep it in the backend environment only.
- `COSTPILOT_EMAIL_FROM` — sender address; defaults to Resend's `onboarding@resend.dev` test sender.

The Compose backend receives both Resend variables from the root `.env`. For local startup, put `COSTPILOT_RESEND_API_KEY` in the root `.env`; the default sender needs no custom domain. Resend's built-in test sender can deliver only to the email address on your Resend account. Sending to another recipient requires a verified sending domain and a sender address on that domain. Resend accepts application emails through its authenticated HTTPS email endpoint; do not place its API key in browser code or expose it through an API response.

If the internal secret is absent, Spring refuses to call FastAPI and FastAPI rejects internal routes. FastAPI returns `401` for a missing header, `403` for a wrong secret, and `503` if its internal secret is not configured. Spring maps upstream failures and invalid responses to a generic `503` without forwarding provider details.

Keep FastAPI private to the application network in production and use TLS between services when traffic leaves a trusted host or private network. Do not add browser-to-FastAPI CORS access; all browser requests should pass through Spring.

## Local startup

1. Start PostgreSQL with the pre-created `costpilot` database and expected schema.
2. Put the OpenRouter key and shared internal secret in `agent-service/.env`, then start FastAPI from `agent-service/`.
3. Put the same shared internal secret in the root `.env`, then start Spring Boot from `costpilot-backend/`; it imports the parent `.env`. Set `COSTPILOT_AGENT_URL=http://localhost:8000` if the agent uses a nondefault address.
4. Start Vite from the quoted `costpilot-frontend ` directory. Its `/api` proxy targets Spring on port 8080.

`GET http://localhost:8000/health` confirms the agent is running and reports whether inference is configured. It does not send a model request. No live OpenRouter request is part of application startup.

## Current limits

The backend grants business API access to `ADMIN` users only. `AccountUser` membership permissions are not yet enforced, so an administrator can select any existing CostPilot account. Agent requests use that selected account's stored billing records. Multi-turn conversation history, streaming responses, saved LLM review history, automatic run events, and recommendation approval/status changes are not implemented.
