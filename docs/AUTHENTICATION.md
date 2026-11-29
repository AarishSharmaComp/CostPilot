# Backend Authentication Setup

## Authentication contract

The backend authenticates an existing row in `users`; it does not create a second user or account-membership model. Email lookup is case-insensitive and normalized to lowercase for login. Passwords are checked with BCrypt (work factor 12). Inactive users and invalid credentials receive the same `401` response.

The authenticated identity is stored in a server-side HTTP session. The session cookie is `COSTPILOT_SESSION`, HttpOnly, SameSite `Lax`, Secure by default, and expires after 30 minutes of inactivity. Successful login rotates an existing session ID and clears the prior CSRF token. Logout invalidates the server session and clears its cookies.

The default servlet session store is process-local. Use a single backend instance, sticky sessions, or a shared session store before running multiple instances; the rate-limit counters are also process-local.

Before authorization, each authenticated request reloads the user's current active status and global role using a projection that does not select the password hash. Disabled or deleted users have their session invalidated and receive `401`; a role change takes effect on that request. If the database cannot be reached, the request fails closed with `503`.

`GET /api/auth/csrf` is public and returns a no-cache CSRF token plus the header name. It also sets the `XSRF-TOKEN` cookie. Send both the cookie and the returned token in the named header for `POST /api/auth/login` and other state-changing requests. Fetch a fresh token after login because login clears the previous token. Logout is a CSRF-protected `POST`.

The implemented endpoints are:

| Method | Route | Access |
|---|---|---|
| `POST` | `/api/auth/login` | Public with CSRF token |
| `GET` | `/api/auth/me` | Authenticated |
| `POST` | `/api/auth/logout` | Authenticated with CSRF token |
| `GET` | `/api/auth/csrf` | Public |
| `GET` | `/api/health` | Public |

All other routes require `ADMIN` until account-level authorization is implemented. Public registration is not available. No CORS allowlist is configured; deploy the browser application and API on the same origin or add a narrowly scoped production origin before using separate origins.

## Login rate limits

The backend counts failed authentication attempts independently for the source IP and normalized email. A successful login releases its reservations. Both limits use a fixed 15-minute window by default; rate-limited requests receive the same generic `429` response regardless of which limit was reached. Email whitespace and casing are normalized before validation and rate-limit lookup.

| Property | Environment variable | Default |
|---|---|---:|
| `costpilot.auth.rate-limit.ip-max-attempts` | `COSTPILOT_AUTH_RATE_LIMIT_IP_MAX_ATTEMPTS` | 30 |
| `costpilot.auth.rate-limit.email-max-attempts` | `COSTPILOT_AUTH_RATE_LIMIT_EMAIL_MAX_ATTEMPTS` | 5 |
| `costpilot.auth.rate-limit.window` | `COSTPILOT_AUTH_RATE_LIMIT_WINDOW` | `15m` |
| `costpilot.auth.rate-limit.max-tracked-identifiers` | `COSTPILOT_AUTH_RATE_LIMIT_MAX_TRACKED_IDENTIFIERS` | 20000 |

The counter map is synchronized, bounded, and process-local. When full, new identifiers are rejected until expired entries are cleaned instead of evicting active counters. For multiple backend instances, use a shared ingress rate limit or shared counter store; process-local limits multiply across instances. `request.getRemoteAddr()` is used as the source address. Behind a reverse proxy, only trust forwarded client IPs after configuring the proxy/container to accept forwarded headers from that trusted proxy and ensure it replaces client-supplied forwarding headers.

## Create the initial administrator once

The bootstrap runner is disabled unless explicitly enabled. It creates one active `ADMIN` using the existing `users` table, normalizes the email, and hashes the password with the application's BCrypt encoder. It refuses to run if an administrator exists or the email is already registered. PostgreSQL transaction advisory locking serializes concurrent bootstrap attempts without changing the schema. The runner rejects a web application context and closes its non-web application context after completion. Run the command from `costpilot-backend/` with web mode disabled:

First verify that the target PostgreSQL database has the existing `users` columns mapped by `User.java` and that the deployed application can validate the current schema. Configure the normal database connection through the deployment's secret manager. Then, in a private Bash session on the backend host, enter the email and password interactively (the password prompt is silent):

```bash
read -r -p 'Administrator email: ' COSTPILOT_BOOTSTRAP_ADMIN_EMAIL
read -r -s -p 'Administrator password: ' COSTPILOT_BOOTSTRAP_ADMIN_PASSWORD
printf '\n'
export COSTPILOT_BOOTSTRAP_ADMIN_EMAIL COSTPILOT_BOOTSTRAP_ADMIN_PASSWORD
java -jar target/costpilot-backend-0.0.1-SNAPSHOT.jar \
  --spring.main.web-application-type=none \
  --costpilot.bootstrap-admin.enabled=true
bootstrap_status=$?
unset COSTPILOT_BOOTSTRAP_ADMIN_EMAIL COSTPILOT_BOOTSTRAP_ADMIN_PASSWORD
exit "$bootstrap_status"
```

Use a unique password with at least 12 characters and no more than 72 UTF-8 bytes. Do not place the password in shell command arguments, source files, or logs. A successful run prints only a generic completion message. If it fails, fix the reported configuration or database issue; do not enable public registration or weaken schema validation. After bootstrap, start CostPilot normally with `costpilot.bootstrap-admin.enabled` absent or false.

The default local configuration sets `SESSION_COOKIE_SECURE=false` for HTTP development. The `prod` profile explicitly sets the session and CSRF cookies Secure. Do not use the local profile for public deployment or commit local environment files.

Local `application.properties` keeps the existing SQL display setting for development. Production deployments must activate the `prod` profile (`SPRING_PROFILES_ACTIVE=prod`); `application-prod.properties` disables Hibernate SQL and JDBC bind-parameter logging. Keep bind logging disabled in any custom logging configuration as well.

## Database and deployment note

This implementation reuses the existing JPA `User` mapping and makes no schema changes or migrations. The repository's PostgreSQL server was not reachable during implementation, so the physical `users` and `account_users` schemas and Flyway history could not be checked. Confirm those tables and columns against the entity mappings before deploying; Hibernate remains in `validate` mode and must not be changed to `update`.

## Remaining access-control work

The current phase grants business API access to administrators only. It does not yet apply `AccountUser` memberships to requests, provide account sharing or administration endpoints, implement password reset, or provide a browser login UI. Do not grant non-admin roles until backend account-level checks are implemented and tested on every account-specific route.
