# CostPilot — FinOps Agent UI (merged build)

React/Vite frontend. Drop this into your existing project — `package.json`
and `index.html` are unchanged from your original upload (same dependencies:
recharts, lucide-react), so `npm install && npm run dev` works as-is.

## What changed vs your original build

Kept from your build: recharts charts, lucide-react icons, working mobile
nav, functional topbar selects, modular component structure.

Kept from the HTML mockup: the state loop. Approving a recommendation now
actually removes it from Recommendations/Approvals, creates a real pending
item in Terraform Center, animates through the apply pipeline, and appends
rows to the Audit Log — all from one shared state object in `App()`. Nothing
is cosmetic-only anymore.

Added: a Resource Detail page (`Resources` → click an EC2 row) whose
"Generate Terraform plan" button feeds the same pipeline. Removed: the
duplicate "Savings Opportunities" sidebar entry, and the very small (7–9px)
font sizes — base is 13–15px now throughout.

Scoped out for this pass: Policies, Settings, Automations. They're safe to
add back the same way — a page component plus a nav entry — once the core
loop is presenting well; they don't need to touch shared state.

## Backend integration points

Mock data lives at the top of `src/main.jsx`. Replace with calls to:

- `GET /api/costs` → costSeries
- `GET /api/resources` → resourceList
- `GET /api/recommendations` → initialRecs
- `POST /api/recommendations/{id}/approve` → handleApprove
- `POST /api/recommendations/{id}/reject` → handleReject
- `POST /api/terraform/{id}/apply` → handleApply
- `GET /api/audit-logs` → audit
- `POST /api/agent/runs` → AgentActivity's script


## Spring Boot integration

The frontend now consumes the CostPilot Spring Boot backend instead of the original mock data.

### Local development

Run the backend on `http://localhost:8080`, then run:

```bash
npm install
npm run dev
```

The Vite development server proxies `/api/*` to the Spring Boot server.

### API base URL

`src/api.js` uses:

```text
VITE_API_BASE_URL=/api
```

For a deployed frontend, set `VITE_API_BASE_URL` to the publicly reachable backend API base URL.

### Currently connected

- `GET /api/health`
- `GET /api/aws/accounts`
- `GET /api/dashboard?accountId={uuid}`
- `GET /api/aws/resources`
- `GET /api/aws/resources/account/{accountId}`
- `GET /api/aws/resources/{resourceId}/metrics`
- `GET /api/aws/resources/{resourceId}/metrics/{metricName}`
- `GET /api/aws/costs?accountId={uuid}`
- `GET /api/aws/costs/trend?accountId={uuid}`
- `GET /api/aws/costs/service-breakdown?accountId={uuid}`
- `GET /api/recommendations`
- `GET /api/recommendations/account/{accountId}`
- `GET /api/recommendations/{recommendationId}/evidence`
- `GET /api/aws/regions?accountId={uuid}`
- `POST /api/aws/regions/sync?accountId={uuid}`
- `PUT /api/aws/regions/{regionCode}?accountId={uuid}`
- `POST /api/aws/accounts/{accountId}/sync`
- `POST /api/recommendations/generate/{accountId}`
- `POST /api/agent/chat` → account-scoped FinOps chat through Spring Boot
- `POST /api/agent/analyze` → account-scoped billing analysis
- `POST /api/agent/validate-recommendation` → advisory LLM review of a saved recommendation

The Agent Activity page runs billing analysis and the recommendation drawer can request an advisory review. Persistent conversation history, agent-run events, Terraform execution, persistent approvals, and audit-log queries remain placeholders until their APIs are implemented.
