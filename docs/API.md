# PulseOps — API Reference

Base path: `/api/v1`. JSON everywhere. Authenticated endpoints take `Authorization: Bearer <accessToken>`.

## Conventions

- **Errors** — every failure returns:
  ```json
  { "timestamp": "...", "status": 403, "code": "MISSING_PERMISSION",
    "message": "Your role does not grant the 'project.manage' permission",
    "path": "/api/v1/...", "fieldErrors": [ { "field": "email", "message": "must be a well-formed email address" } ] }
  ```
  `code` is stable and machine-readable; `message` is safe to show users. `fieldErrors` appears only on `VALIDATION_FAILED`.
- **Pagination** — list endpoints accept `page` (0-based, default 0) and `size` (default 25, max 100) and return
  `{ "content": [...], "page": 0, "size": 25, "totalElements": 42, "totalPages": 2 }`.
- **Organization scope** — routes under `/organizations/{orgId}/...` require an *active* membership. Non-members receive **404 `ORGANIZATION_NOT_FOUND`** (existence is not revealed). Insufficient role → **403 `MISSING_PERMISSION`**.
- **Rate limits** — exceeded limits return **429 `RATE_LIMITED`**.

---

## Authentication (`/auth`, public)

The refresh token is never in a response body: it is set as cookie `pulseops_refresh` (HttpOnly, Secure, SameSite=Strict, Path=/api/v1/auth). `/auth/refresh` and `/auth/logout` additionally require header **`X-PulseOps-Client: web`** (CSRF defence).

| Method & path | Body | Success | Notable errors |
|---|---|---|---|
| `POST /auth/register` | `{email, password, fullName}` | **202** `{status:"verification_pending"}` — or **201** `{status:"active"}` when verification is disabled | 400 `WEAK_PASSWORD`/`PASSWORD_TOO_LONG`/`VALIDATION_FAILED`; 409 `EMAIL_IN_USE` (only when verification disabled) |
| `POST /auth/verify-email` | `{token}` | 200 | 400 `INVALID_OR_EXPIRED_TOKEN` |
| `POST /auth/resend-verification` | `{email}` | **202** always | 429 |
| `POST /auth/login` | `{email, password}` | 200 `{accessToken, tokenType:"Bearer", expiresAt, user}` + refresh cookie | 401 `INVALID_CREDENTIALS`; 403 `EMAIL_NOT_VERIFIED`/`ACCOUNT_DISABLED`; 429 |
| `POST /auth/refresh` | — (cookie) | 200 same shape as login; cookie **rotated** | 401 `SESSION_INVALID`; 401 `SESSION_REVOKED` (token reuse → all sessions revoked); 403 `CSRF_CHECK_FAILED` |
| `POST /auth/logout` | — (cookie) | 204, cookie cleared | 403 `CSRF_CHECK_FAILED` |
| `POST /auth/forgot-password` | `{email}` | **202** always | 429 |
| `POST /auth/reset-password` | `{token, newPassword}` | 204; **all sessions revoked** | 400 `INVALID_OR_EXPIRED_TOKEN`/`WEAK_PASSWORD` |

Emailed links have the form `{PULSEOPS_APP_BASE_URL}/verify-email#token=…` and `…/reset-password#token=…`: the token is in the URL fragment, which browsers never send to a server, and the web app posts it to the endpoints above. Links with `?token=…` (sent before 2026-12-01) still work.

Password rules: 12+ characters, at most 72 bytes (BCrypt limit — rejected, never truncated), not a common password, not equal to the email, not trivially repetitive.

Rate limits: login 30/5 min per IP and 10/5 min per email · register 10/h per IP · emails (forgot/resend) 10/h per IP and 3/h per email · token submission 20/10 min per IP · refresh 120/5 min per IP.

## Current user (`/users/me`, bearer)

| Method & path | Body | Success |
|---|---|---|
| `GET /users/me` | — | `{id, email, fullName, status, emailVerifiedAt, lastLoginAt, createdAt}` |
| `PATCH /users/me` | `{fullName}` | updated user |
| `POST /users/me/password` | `{currentPassword, newPassword}` | 204 — every session revoked, re-login required; 429 `RATE_LIMITED` after 5 attempts in 15 minutes |
| `POST /users/me/sessions/revoke-all` | — | 204 — "sign out everywhere" |

## Organizations (bearer)

| Method & path | Permission | Body | Success |
|---|---|---|---|
| `POST /organizations` | any user | `{name, description?}` | **201** organization; caller becomes OWNER |
| `GET /organizations` | any user | — | organizations the caller actively belongs to, with `myRole` |
| `GET /organizations/{orgId}` | member | — | organization |
| `PATCH /organizations/{orgId}` | `org.manage` | `{name?, description?}` | organization |
| `DELETE /organizations/{orgId}` | `org.manage` | `{confirmSlug}` | 204 (soft delete; members lose access immediately) |
| `GET /organizations/{orgId}/access` | member | — | `{organizationId, role, permissions[]}` — caller's effective permissions |
| `GET /organizations/{orgId}/roles` | member | — | roles with permission codes |

Organization view: `{id, name, slug, description, status, myRole, createdAt}`. Slugs are generated (`acme-corp-3f9a1c`) and immutable.

## Members (bearer)

| Method & path | Permission | Body | Success / errors |
|---|---|---|---|
| `GET /organizations/{orgId}/members` | member | — | page of `{memberId, userId, email, fullName, roleId, role, status, joinedAt}` |
| `POST /organizations/{orgId}/members` | `org.members.manage` | `{email, role}` | **201** `{memberId}`; 404 `USER_NOT_FOUND` (account must exist); 409 `ALREADY_MEMBER`; 403 `OWNER_REQUIRED`; 429 `RATE_LIMITED` (30 additions per hour per user) |
| `PATCH /organizations/{orgId}/members/{memberId}` | `org.members.manage` | `{role}` | 204; 403 `OWNER_REQUIRED`; 409 `LAST_OWNER` |
| `DELETE /organizations/{orgId}/members/{memberId}` | `org.members.manage` | — | 204; 403 `OWNER_REQUIRED`; 409 `LAST_OWNER` |
| `POST /organizations/{orgId}/leave` | member | — | 204; 409 `LAST_OWNER` |

Roles: `OWNER` (everything), `ADMIN` (everything except `org.manage`), `MEMBER` (read + incident management), `VIEWER` (read-only). Only an OWNER can grant, change or remove the OWNER role; the last OWNER can never be removed or demoted.

## Audit log (bearer)

| Method & path | Permission | Query | Success |
|---|---|---|---|
| `GET /organizations/{orgId}/audit-logs` | `audit.read` | `page`, `size`, `action` (prefix, e.g. `member.`) | page of `{id, actorId, actorEmail, action, resourceType, resourceId, ipAddress, detailsJson, createdAt}` |

## Health

`GET /actuator/health` (public, no details) · `GET /actuator/info`. All other actuator endpoints are not exposed.

## Projects (bearer)

Enums are documented in UPPER_SNAKE case and accepted case-insensitively (`production` = `PRODUCTION`).

| Method & path | Permission | Body / query | Success / errors |
|---|---|---|---|
| `GET /organizations/{orgId}/projects` | `project.read` | `q` (name search), `status` (`ACTIVE`/`ARCHIVED`), `page`, `size` | page of projects |
| `POST /organizations/{orgId}/projects` | `project.manage` | `{name, description?, techStack?, environment?, region?, applicationType?}` | **201**; 409 `PROJECT_NAME_TAKEN` |
| `GET /organizations/{orgId}/projects/{projectId}` | `project.read` | — | project; 404 `PROJECT_NOT_FOUND` |
| `PATCH /organizations/{orgId}/projects/{projectId}` | `project.manage` | any subset of the create fields (blank clears optional text) | project |
| `POST …/projects/{projectId}/archive` · `/restore` | `project.manage` | — | project. Archived projects accept no new services, keys or telemetry |
| `DELETE …/projects/{projectId}` | `project.manage` | `{confirmName}` | 204. Soft delete; its services are deleted and **all its keys revoked** in the same transaction |

Project: `{id, name, description, techStack, environment (DEVELOPMENT|TESTING|STAGING|PRODUCTION|OTHER), region, applicationType, status, serviceCount, connectedServiceCount, createdAt, updatedAt}`.

## Services (bearer)

| Method & path | Permission | Body / query | Success / errors |
|---|---|---|---|
| `GET /organizations/{orgId}/services` | `project.read` | `projectId?`, `q?`, `page`, `size` | page of services (all projects) |
| `GET …/projects/{projectId}/services` | `project.read` | `q?`, `page`, `size` | page of services |
| `POST …/projects/{projectId}/services` | `project.manage` | `{name, description?, technology?}` | **201**; 409 `SERVICE_NAME_TAKEN` / `PROJECT_ARCHIVED` |
| `GET` / `PATCH /organizations/{orgId}/services/{serviceId}` | read / manage | `{name?, description?, technology?}` | service |
| `POST …/services/{serviceId}/archive` · `/restore` | `project.manage` | — | service (archiving disables ingestion) |
| `DELETE …/services/{serviceId}` | `project.manage` | — | 204; service-scoped keys revoked |

Service: `{id, projectId, projectName, name, description, technology (JAVA_SPRING_BOOT|PYTHON|NODEJS|DOTNET|GO|CUSTOM_REST|OPENTELEMETRY|OTHER), status, connection: {integrationType, status, firstTelemetryAt, lastTelemetryAt, lastError}, createdAt}`.

## Integration credentials (bearer, `credential.manage`)

| Method & path | Body | Success / errors |
|---|---|---|
| `GET …/projects/{projectId}/credentials` | — | list of `{id, projectId, serviceId, name, keyPrefix, status, expiresAt, revokedAt, lastUsedAt, rotatedFromId, createdAt}` — never the key |
| `POST …/projects/{projectId}/credentials` | `{name, serviceId?, expiresInDays? (1–365)}` | **201** `{credential, key, notice}` — **the only time the key is ever returned** (`Cache-Control: no-store`); 400 `SERVICE_NOT_IN_PROJECT`; 409 `PROJECT_ARCHIVED` |
| `POST /organizations/{orgId}/credentials/{id}/revoke` | — | credential (status `REVOKED`) |
| `POST /organizations/{orgId}/credentials/{id}/rotate` | `{graceHours? (0–72)}` | `{credential, key, notice}` — new key, same scope; old key revoked now, or valid until the grace deadline; 409 `CREDENTIAL_NOT_ACTIVE` |

Keys look like `po_` + 43 URL-safe characters. Omit `serviceId` for a project-wide key (batches must then name their service). Status is `EXPIRED` once `expiresAt` passes.

## Integration onboarding (bearer)

| Method & path | Permission | Body / query | Success |
|---|---|---|---|
| `GET …/services/{serviceId}/integration` | `project.read` | — | `{serviceId, integrationType, status, firstTelemetryAt, lastTelemetryAt, lastError, receivingNow, usableKeys, nextStep}` — poll this in the "Verify connection" step |
| `PUT …/services/{serviceId}/integration` | `project.manage` | `{type: JAVA_AGENT|REST_API|OTLP}` | status view |
| `POST …/integration/disable` · `/enable` | `project.manage` | — | status view; disabled services reject telemetry (403 `INGESTION_DISABLED`) |
| `GET …/integration/instructions?type=REST_API` | `project.read` | — | `{type, available, unavailableReason, endpoint, steps[{title, description, snippet}]}` |

Connection status: `NOT_CONNECTED` → `WAITING_FOR_DATA` (method chosen) → `CONNECTED` **only after telemetry is actually processed**. `CONNECTION_ERROR` when an authenticated sender's data was rejected before ever connecting; `DISABLED` by user or when a service is archived/deleted. `receivingNow` is false if nothing arrived in the last 15 minutes. JAVA_AGENT/OTLP instructions report `available: false` until the OTLP receiver ships (Phase 7).

## Telemetry ingestion — REST (integration key)

`POST /api/v1/ingest/v1/events` — authenticated with header **`X-PulseOps-Key: po_…`** (or `Authorization: Bearer po_…`); user JWTs are not accepted here. `Content-Type: application/json`, uncompressed, max 1 MiB (`PULSEOPS_INGEST_MAX_BYTES`).

```json
{
  "service": "Order Service",
  "events": [
    {"type": "performance", "name": "GET /orders/{id}", "timestamp": "2026-11-21T10:15:30Z",
     "httpMethod": "GET", "route": "/orders/{id}", "statusCode": 200, "durationMs": 42.5,
     "traceId": "4bf92f3577b34da6a3ce929d0e0e4736", "attributes": {"region": "ap-south-1"}},
    {"type": "error", "name": "PaymentDeclined", "timestamp": "2026-11-21T10:15:31Z",
     "message": "Card issuer declined", "errorType": "PaymentException", "stackTrace": "..."},
    {"type": "metric", "name": "queue.depth", "timestamp": "2026-11-21T10:15:32Z", "value": 17, "unit": "jobs"},
    {"type": "business", "name": "order.placed", "timestamp": "2026-11-21T10:15:33Z", "attributes": {"amount": 49.9}}
  ]
}
```

| Field | Rules |
|---|---|
| `service` | Required for project-wide keys (must already exist — services are never auto-created); optional for service-scoped keys but must match |
| `events` | 1–500 per batch (`PULSEOPS_INGEST_MAX_BATCH`); the whole batch is rejected if any event is invalid |
| `type` | `custom`, `error`, `performance`, `metric`, `business` |
| `name` | 1–200 printable characters |
| `timestamp` | ISO-8601 with offset; not older than 7 days, not more than 5 minutes in the future |
| `attributes` | ≤ 50 keys (≤ 100 chars); values string (≤ 1000 chars), number or boolean |
| performance | `durationMs` 0–3,600,000 required; `statusCode` 100–599; `route` (template) or `path` (raw path, templated automatically: `/orders/123` → `/orders/{id}`). Without route/path it is stored as a non-HTTP measurement |
| metric | `value` (finite number) required, `unit` optional |
| error | `message` (≤ 4000, truncated), `errorType`, `stackTrace` (≤ 16000, truncated); also written as an ERROR log line |
| `traceId` / `spanId` | 32 / 16 hex characters (W3C), optional |

**Responses:** **202** `{batchId, accepted}` once validated and queued (processing is asynchronous) · 400 `VALIDATION_FAILED` with `fieldErrors` like `events[3].timestamp` / `MALFORMED_JSON` / `SERVICE_REQUIRED` · 401 `INVALID_CREDENTIAL` / `CREDENTIAL_REVOKED` / `CREDENTIAL_EXPIRED` · 403 `SERVICE_SCOPE_MISMATCH` / `PROJECT_ARCHIVED` / `SERVICE_ARCHIVED` / `INGESTION_DISABLED` · 404 `UNKNOWN_SERVICE` · 413 `PAYLOAD_TOO_LARGE` · 415 (non-JSON or compressed) · 429 `RATE_LIMITED` (600 batches/min/key) and 503 `INGEST_BUSY` (queue full), both with `Retry-After`.

**Privacy:** attributes whose names indicate secrets (password, token, authorization, cookie, API key, card number, CVV, …) are stored as `[REDACTED]`; bearer tokens, JWTs, PulseOps keys, URL credentials, `password=…` pairs and Luhn-valid card numbers are scrubbed from all text.

## Deployment announcements (integration key) — ADR-031

`POST /api/v1/ingest/v1/deployments` — a CI/CD pipeline records that a version went live. Same key header, service attribution, rate limit and error codes as REST telemetry; body at most 16 KiB.

```json
{"service": "order-service", "version": "1.4.3", "environment": "production",
 "commitSha": "a1b2c3d4", "description": "Faster checkout", "deployedAt": "2026-12-01T10:15:00Z"}
```

| Field | Rules |
|---|---|
| `service` | As for telemetry: required with project-wide keys |
| `version` | Required, 1–128 characters (control characters removed) |
| `environment` | Optional, ≤ 64 characters |
| `commitSha` | Optional, 7–64 hexadecimal characters (stored lower-case) |
| `description` | Optional, ≤ 1000 characters |
| `deployedAt` | Optional ISO-8601 time within the last 30 days, not in the future; default now |

**201** with the stored deployment (as in the deployment list below, including `previousVersion`) · 400 `VALIDATION_FAILED` · 401/403/404/429 as for telemetry.

Versions are also **detected** without any call: OpenTelemetry's `service.version` resource attribute (plus `deployment.environment.name` / `deployment.environment` and `vcs.ref.head.revision`) is read from every OTLP export. A version counts as a new deployment the first time it is seen, or when it comes back after more than an hour's absence while another version is current (a rollback). Old and new versions reporting side by side during a rolling update create no extra deployments; an announced deployment is confirmed (not duplicated) when its version's telemetry arrives within 24 hours.

## Telemetry ingestion — OpenTelemetry OTLP/HTTP (integration key)

`POST /otlp/v1/traces`, `POST /otlp/v1/logs`, `POST /otlp/v1/metrics` — the standard OTLP/HTTP paths, so exporters only need `OTEL_EXPORTER_OTLP_ENDPOINT=<ingest-base-url>/otlp`. Same key headers and security chain as REST.

| Aspect | Behaviour |
|---|---|
| Encoding | **Binary protobuf only** (`Content-Type: application/x-protobuf`). OTLP/JSON and gRPC are not supported (415 with a hint to set `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf`) |
| Compression | `Content-Encoding: gzip` or none. Compressed body ≤ `PULSEOPS_INGEST_MAX_BYTES` (1 MiB default); decompressed ≤ 16 MiB (decompression bombs → 413) |
| Service | Service-scoped key: everything goes to the key's service, whatever `service.name` says. Project-wide key: each resource's `service.name` must name an existing service of the project (case-insensitive) |
| Spans | IDs must be 16/8 bytes and non-zero; start time within −7 days / +5 minutes. Stored in `distributed_traces`; a retried span (same tenant + trace + span ID) is ignored |
| Derived data | SERVER spans with an HTTP method → API request metrics (route from `http.route`, else templated `url.path`); spans with `db.system[.name]` → `database_operations` (statement sanitized to its shape); `exception` span events → ERROR logs linked to the trace |
| Logs | Severity number (or text) → TRACE…FATAL; body redacted, ≤ 8000 chars; trace/span IDs kept for correlation |
| Metrics | Downsampled to one row per (metric, attribute set, minute): count/sum/min/max/last. Gauges and sums keep values; histograms/summaries keep count, sum, min, max. ≤ 2000 series per request (extra points rejected) |
| Attributes | ≤ 64 per item; keys ≤ 128, strings ≤ 1000 (stack traces ≤ 16000); SQL attributes sanitized; secret-like keys `[REDACTED]`; `process.command_line`/`process.command_args` dropped |

**Responses:** **200** with `Export{Trace,Logs,Metrics}ServiceResponse`. Items that cannot be accepted individually — invalid IDs, out-of-window timestamps, or (project-wide keys) a resource naming an unknown/archived/disabled service while other resources are fine — are reported in `partial_success` (`rejected_spans` / `rejected_log_records` / `rejected_data_points` + `error_message`) so exporters log rather than retry them. Whole-request failures return a protobuf **`google.rpc.Status`** body: 400 `MALFORMED_PROTOBUF` / `MALFORMED_GZIP`, 401 key errors, 403 project/scope errors, 404 `UNKNOWN_SERVICE` (when no resource could be attributed), 413, 415, 429 and 503 (both with `Retry-After: 30`).

---

## Monitoring — applications and APIs (JWT; permission `telemetry.read`)

All under `/api/v1/organizations/{orgId}`. Time range: `from`, `to` as ISO-8601 instants (default: the last hour; at most 31 days; `to` ≤ now + 5 min), aligned to whole steps. Series `step` (seconds) is one of 60, 300, 900, 3600, 21600, 86400 — chosen automatically for ≤ 360 points unless given (≤ 1440 points). Latencies in ms, rates as fractions 0–1. **Absent data is null, never 0 ms**; a bucket without requests reports `requests: 0` and null latency. Percentiles are computed from merged latency histograms (ADR-014), never averaged. `errorRate` = 5xx / all requests; 4xx are reported separately as `clientErrors`.

| Endpoint | Returns |
|---|---|
| `GET /monitoring/overview?from&to&projectId` | Org totals (requests, req/s, error rate, p95 from the merged histogram), service counts by health, `attention` (CRITICAL/WARNING or connection ERROR, worst first) and `allServices` |
| `GET /services/{id}/monitoring/summary?from&to` | Requests, req/s, server/client errors, error rate, avg/p50/p95/p99/max, counts per status class, connection status, `health` {status, reasons} |
| `GET /services/{id}/monitoring/timeseries?from&to&step[&method&route]` | Evenly spaced points: requests, req/s, errors, error rate, avg/p50/p95/p99 — for the service, or one endpoint when `method` and `route` (the route template) are given |
| `GET /services/{id}/monitoring/endpoints?from&to&sort&search&limit` | Endpoints (method + route template) with the same statistics and `lastSeen`; `sort` = `requests` (default), `errors`, `error_rate`, `p95`, `p99`, `avg`, `route`; `search` filters routes (contains); `limit` 1–200 (default 50) |
| `GET /services/{id}/monitoring/runtime?from&to&step` | JVM runtime series from OTLP metrics when exported (OpenTelemetry Java agent 2.x names): `cpuUtilization` (0–1), `heapUsedBytes`, `heapLimitBytes`, `threads`, `loadedClasses`; `available=false` and nulls when the service sends none; `metricNames` lists what it does send |

**Health** (ADR-020): `NO_DATA` (no requests), `HEALTHY` (also when fewer than 20 requests — too few to judge), `WARNING` (5xx rate ≥ 1 % or p95 ≥ 500 ms), `CRITICAL` (5xx rate ≥ 5 % or p95 ≥ 1000 ms), with human-readable `reasons`. Errors: 400 `INVALID_TIME_RANGE` / `INVALID_SORT` / `METHOD_REQUIRED` / `INVALID_METHOD`; 404 for unknown services or non-members.

## Monitoring — database (JWT; permission `telemetry.read`)

Under `/api/v1/organizations/{orgId}/services/{serviceId}/monitoring/database`, same `from`/`to`/`step` rules as above. Statements are the shapes stored at ingestion (literals replaced by `?`); parameter values are never collected. Durations are **exact** percentiles over individual calls. `slowMs` (1–600000, default 500) defines a slow call.

| Endpoint | Returns |
|---|---|
| `GET /summary?from&to&slowMs` | Calls, calls/s, errors, error rate, slow calls, total time, avg/p50/p95/p99/max, breakdown by database system × operation type (with share of time), `health` (database thresholds: WARNING at ≥ 1 % errors or p95 ≥ 200 ms, CRITICAL at ≥ 5 % or ≥ 1000 ms) |
| `GET /operations?from&to&sort&search&limit&slowMs` | Query shapes (system, type, statement, table) with calls, errors, slow calls, total time, **share of database time**, avg/p50/p95/p99/max, `lastSeen`, `slowestTraceId`; `sort` = `total_time` (default), `calls`, `avg`, `p95`, `p99`, `max`, `errors`, `error_rate`, `slow`; `search` matches statement or table |
| `GET /timeseries?from&to&step&operation&slowMs` | Calls, calls/s, errors, slow calls, avg/p50/p95/p99 per step, for all calls or one statement |
| `GET /calls?from&to&minDurationMs&errorsOnly&limit` | Individual calls, slowest first, with error message and trace/span IDs (default: calls ≥ 500 ms; with `errorsOnly=true` default 0 ms) |
| `GET /pool?from&to&step` | Connection-pool gauges summed across pools — `used`, `idle`, `max`, `pending`, `peakUsed` — when reported (stable `db.client.connection.*` or older `db.client.connections.*` names, e.g. HikariCP via the Java agent); `available=false` otherwise |

The organization overview also includes `database` totals (calls, errors, error rate, slow calls, p95, health).

## Logs and traces (JWT; permission `telemetry.read`)

Under `/api/v1/organizations/{orgId}`; same `from`/`to` rules (default last hour, ≤ 31 days). Lists are **newest first with keyset pagination**: pass the returned `nextCursor` as `cursor` for the next page (`null` on the last page). Log messages and attributes were redacted at ingestion.

| Endpoint | Returns |
|---|---|
| `GET /logs?from&to&serviceId&minLevel&levels&q&traceId&cursor&limit` | Log entries (service name, time, level, message, logger, trace/span IDs, attributes). `minLevel` (TRACE…FATAL, `WARNING` accepted) or exact `levels` (comma list); `q` = case-insensitive text in the message (≤ 200 chars); `traceId` = 32 hex; `limit` 1–500 (default 100) |
| `GET /logs/histogram?from&to&step&…same filters` | Per step: total and count per level (log volume chart) |
| `GET /traces?from&to&serviceId&minDurationMs&errorsOnly&name&sort&cursor&limit` | Traces with a span in the window (and service): start, duration (first span start → last span end), span and error counts, number of services, root operation and service, `entryName` (first SERVER span, e.g. `POST /api/orders` — clearer than an HTTP-client root named only `POST`), `complete` (root span received). `sort` = `recent` (paginated) or `slowest`; `name` filters the root or entry operation; `limit` 1–200 (default 50) |
| `GET /traces/{traceId}` | All spans (≤ 2000) as a depth-first tree — `depth`, `offsetMs` from trace start, duration, status, attributes, `orphan` when the parent span was not received — plus the trace's logs (≤ 500), services, totals, `complete`, `truncated` |

Errors: 400 `INVALID_TIME_RANGE`, `INVALID_LEVEL`, `INVALID_TRACE_ID`, `INVALID_CURSOR`, `INVALID_SORT`, `INVALID_DURATION`, `QUERY_TOO_LONG`; 404 `TRACE_NOT_FOUND` (also for another organization's trace ID).

## Anomalies (JWT)

Under `/api/v1/organizations/{orgId}/anomalies`. Produced every minute by the detection job (ADR-024) from the ML service's findings (ADR-023); one **active** anomaly per service × metric × scope (`service` or an endpoint like `GET /api/orders/{id}`), merged while it persists and **resolved** automatically after 10 minutes without recurrence.

| Endpoint | Permission | Returns |
|---|---|---|
| `GET ?from&to&status&serviceId&minSeverity&cursor&limit` | `incident.read` | Anomalies that were active in the window, newest detection first, keyset-paginated. `status` = `active` (open + linked, default), `open`, `linked`, `resolved`, `dismissed`, `all`; `minSeverity` = low…critical. Each: metric (`request_rate`, `response_latency`, `error_rate`, `db_duration`, `connection_utilization`), scope, type (`spike`/`drop`), severity, observed vs expected, score (robust z), human-readable `reason`, detected/last-seen times, window, occurrences, status, evidence (detector, spread, baseline size, sensitivity) |
| `GET /{id}` | `incident.read` | One anomaly |
| `POST /{id}/dismiss` | `incident.manage` | Marks an active anomaly as a false positive (audited `anomaly.dismissed`); 409 `ANOMALY_NOT_ACTIVE` otherwise |
| `GET /detection-status` | `incident.read` | Job health for **this organization only**: enabled, last run/success, last error (ML service unavailable, or a generic message when this organization's data could not be processed), this organization's services/series evaluated, series not judged with counts per reason (e.g. `insufficient history`), findings |

## Incidents (JWT)

Under `/api/v1/organizations/{orgId}/incidents`. **Automatic** incidents are opened by correlation after each detection run (ADR-025): new anomalies of a project join that project's active automatic incident, or open one when there are at least two of them or one is high/critical. Severity follows the worst linked anomaly; title and summary are regenerated until a person acts on the incident. When every linked anomaly has ended (resolved or dismissed), an `anomalies_recovered` event is added and an incident still `open` is resolved automatically ("Automatically resolved: all related anomalies recovered."); incidents someone is working on stay as they are. **Manual** incidents are created by users.

Lifecycle: `open` → `investigating` | `acknowledged` | `resolved`; `investigating` ↔ `acknowledged`; both → `resolved`; `resolved` → `open` (reopen) | `closed`; `closed` is final. Other moves return 409 `INVALID_TRANSITION`.

| Endpoint | Permission | Returns |
|---|---|---|
| `GET ?from&to&status&minSeverity&projectId&serviceId&cursor&limit` | `incident.read` | Incidents active at any time in the window, newest first, keyset-paginated. `status` = `active` (open + investigating + acknowledged, default), one status, or `all`. `serviceId` matches the incident's service or any linked anomaly's service. Each: project/service names, title, summary, severity, status, source (`automatic`/`manual`), detected/acknowledged/resolved/closed times, assignee, creator, resolution notes, anomaly count |
| `POST` `{projectId, serviceId?, title, summary?, severity}` | `incident.manage` | 201 + detail of a new manual incident (audited `incident.created`); 404 `PROJECT_NOT_FOUND`, 400 `SERVICE_NOT_IN_PROJECT` / `INVALID_SEVERITY` |
| `GET /{id}` | `incident.read` | Detail: incident, affected services, linked anomalies, timeline (created, anomaly_linked, anomalies_recovered, status/severity changes, assignment, edits, comments; actor `null` = automatic), comments, and **evidence** gathered for the incident's period (from 5 minutes before the first anomaly's window until resolution or now) and affected services: up to 50 WARN+ logs, the 10 slowest traces, 10 failing traces, the 10 database statements with the highest p95 |
| `PATCH /{id}` `{status?, severity?, assigneeId?, unassign?, title?, summary?, resolutionNotes?}` | `incident.manage` | Updated detail. Each change adds a timeline event with the user as actor and the update is audited `incident.updated`; the assignee must be an active member (400 `ASSIGNEE_NOT_MEMBER`). Acknowledged/resolved/closed times are set by the transitions; reopening clears resolution |
| `POST /{id}/comments` `{body}` | `incident.manage` | 201 + comment |
| `DELETE /{id}/comments/{commentId}` | `incident.manage` | 204; only the author's own comments (404 `COMMENT_NOT_FOUND` otherwise); a `comment_deleted` event stays in the timeline |

### Root-cause analysis (Phase 14)

| Endpoint | Permission | Returns |
|---|---|---|
| `GET /incidents/{id}/analysis` | `incident.read` | The stored analysis: `analyzedAt` (null before the first run), the analysed `period` and the `baseline` before it, `hypotheses` (best first: `code`, `title`, `summary`, `confidence` 0–0.9 with `confidenceLabel` likely/possible/weak, `serviceName`, supporting `observations` with numbers, `against` (observations that argue against it), troubleshooting `steps`, evidence references: `traceIds`, `operation`, `logMessage`, `dependency`), `similarIncidents` (resolved/closed incidents of the last year by TF-IDF cosine similarity ≥ 0.2: `incidentId`, `title`, `similarity`, `sharedTerms`, `resolutionNotes`) and a `note` that no hypothesis is confirmed |
| `POST /incidents/{id}/analysis` | `incident.manage` | Analyses again with the latest telemetry, replaces the stored result, audited `incident.analysis_run` |

Automatic incidents are analysed by the detection job when they are created and again whenever they gain anomalies (at most every 5 minutes). A `recommendation_added` timeline event records each change of the leading hypothesis.

## Alerts (JWT) — Phase 15

Under `/api/v1/organizations/{orgId}/alerts`. Reading needs `incident.read`; changing needs `alert.manage` (Owner, Admin).

**Rules** — `metric` and the unit of `threshold`: `error_rate` (% of requests answered 5xx), `availability` (% not 5xx), `p95_latency` / `p99_latency` / `avg_latency` (ms), `request_rate` (req/s), `db_duration` (database p95, ms), `service_unavailable` (no requests at all in the window from a service that has sent data before; no threshold), `incident_opened` (an incident at or above the rule's `severity`; no threshold). `operator` = `gt|gte|lt|lte`; `windowSeconds` = whole minutes, 60–86400 (default 300); `minRequests` (default 20) = rate and latency rules are not judged with less traffic in the window (state is kept); scope = `serviceId`, or `projectId`, or neither (every active service); `channelIds`; `enabled`; `notifyOnResolve` (default true).

| Endpoint | Returns |
|---|---|
| `GET /rules`, `GET /rules/{id}` | Rules with metric label and unit, scope names, channels, number of alerts `firing`, `lastEvaluatedAt` |
| `POST /rules` (201), `PUT /rules/{id}`, `DELETE /rules/{id}` (204) | Audited `alert_rule.*`. 400 `INVALID_METRIC` / `INVALID_OPERATOR` / `INVALID_THRESHOLD` (e.g. a percentage over 100) / `INVALID_WINDOW` / `INVALID_SEVERITY` / `CHANNEL_NOT_FOUND`, 404 for a service or project of another organization |
| `GET /channels` | Channels with `target` shown as the email address, or for webhook/Slack only `scheme://host/…` (paths often contain secrets), last delivery time and status, number of rules |
| `POST /channels` `{name, type: email\|webhook\|slack, target}` (201), `PATCH /channels/{id}` `{name?, target?, enabled?}`, `DELETE /channels/{id}` (204) | Webhook/Slack URLs must be `https://` (plain `http://` only with `PULSEOPS_ALLOW_HTTP_WEBHOOKS=true`); 409 `CHANNEL_NAME_TAKEN` |
| `POST /channels/{id}/test` | Sends a test message now and returns the delivery record (`status` sent/failed and `error`); 429 `RATE_LIMITED` after 10 tests per hour per organization |
| `GET /events?from&to&state=firing\|resolved\|all&ruleId&serviceId&cursor&limit` | Alert history, newest first with keyset pagination: rule, service or incident, state, severity, observed value, threshold, message, start/last value/resolution times and every delivery (`channelName`, `kind` firing/resolved, `status`, `attempts`, `error`) |
| `GET /notifications?limit` | The latest deliveries, including tests |
| `GET /status` | Evaluator health: enabled, last run, last success for this organization, and a generic error only when this organization's rules could not be evaluated. Counts are platform-wide and therefore returned as 0 |

**Delivery** — webhook bodies are JSON: `type` (`alert.firing`, `alert.resolved`, `alert.test`), `subject`, `text`, `rule` {id, name, metric, operator, threshold, windowSeconds, severity}, `service` {id, name}, `incident` {id, title}, `value`, `message`, `startedAt`, `resolvedAt`, `url`; headers `X-PulseOps-Event` and `User-Agent: PulseOps-Alerts/1.0`; redirects are not followed; a 2xx answer counts as delivered. Slack receives `{"text": …}`. Email goes through the configured SMTP server. Failed deliveries are retried on later runs, up to 3 attempts within 24 hours. Before every webhook call the host is resolved and loopback, private, link-local, carrier-grade-NAT and metadata addresses are refused unless `PULSEOPS_ALLOW_PRIVATE_WEBHOOKS=true` (self-hosted only).

## Analytics (JWT; permission `analytics.read`) — Phase 16

Under `/api/v1/organizations/{orgId}/analytics`, same `from`/`to`/`step` rules as monitoring (default last hour, ≤ 31 days).

| Endpoint | Returns |
|---|---|
| `GET /traffic?from&to&step&projectId` | Organization-wide series (requests, req/s, server/client errors, error rate, avg/p50/p95/p99 from merged histograms) of all active services, or one project |
| `GET /endpoints?from&to&projectId&sort&limit` | Endpoints across services with their service, ranked like the service endpoint list (`sort` = requests, errors, error_rate, p95, p99, avg, route; default 10) |
| `GET /incidents?from&to&step` | Incidents detected in the period: opened, automatic, resolved, active now, by severity; time to acknowledge and to resolve (average and median seconds, with counts); opened/resolved per step; services most involved; anomalies by metric (serious = high/critical); most common leading root-cause hypotheses; alert rules that fired most, with average firing duration |
| `GET /reliability?from&to&projectId` | Per service: requests, availability (share not answered 5xx; null without traffic), error rate, p95, incidents and anomalies in the period — least available first |

## Service level objectives (JWT) — ADR-035

Under `/api/v1/organizations/{orgId}/slos`. Reading needs `telemetry.read`; changing needs `project.manage`; adding the recommended alerts needs `alert.manage`.

| Endpoint | Returns |
|---|---|
| `GET ?projectId&serviceId` | `{slos, latencyThresholds, windows}`. Each SLO: `id, name, description, projectId, projectName, serviceId, serviceName, objective` (`availability`/`latency`), `objectiveText`, `targetPercent`, `latencyThresholdMs`, `windowDays`, `httpMethod`, `routeTemplate`, `alertRules`, `createdAt`, `updatedAt` and `health`: `status` (`healthy`, `at_risk`, `breached`, `no_data`), `windowStart`, `windowEnd`, `dataSince`, `validRequests`, `badRequests`, `sli` (0–1), `budgetRemaining` (1 untouched, ≤ 0 spent), `badRequestsLeft`, `burnRate1h`, `burnRate6h`, `burnRate24h`, `hoursToExhaustion` (at the 6-hour rate) |
| `GET /{id}` | `{slo, stepSeconds, series, alertRules}`: points every hour (7/14-day windows) or 6 hours (28/30) with `validRequests`, `badRequests`, `sli` and the cumulative `budgetRemaining`; the burn-rate rules attached |
| `POST` (201), `PUT /{id}` | Body `{name, description?, serviceId, objective, targetPercent (50–99.999, ≤ 3 decimals), latencyThresholdMs? (a latency histogram bound, required for latency), windowDays (7, 14, 28, 30), httpMethod?, routeTemplate?}` (method and route together or neither). Audited `slo.created` / `slo.updated`. 400 `INVALID_NAME` / `SERVICE_REQUIRED` / `INVALID_OBJECTIVE` / `INVALID_TARGET` / `INVALID_THRESHOLD` / `INVALID_WINDOW` / `INVALID_ENDPOINT` / `INVALID_METHOD`; 404 `SERVICE_NOT_FOUND`; 409 `SLO_NAME_TAKEN` |
| `DELETE /{id}` | 204; its burn-rate rules and their history go with it. Audited `slo.deleted` |
| `POST /{id}/recommended-alerts` `{channelIds}` | 201 + detail: creates "<name>: fast burn" (`slo_burn_rate` ≥ 14.4 over 1 h, high) and "<name>: slow burn" (≥ 6 over 6 h, medium) |

Burn-rate alert rules use `metric: slo_burn_rate` with `sloId` (the SLO decides the service; `serviceId`/`projectId` are ignored) and a threshold in × (0–1000). They fire when the rate over the window and over a twelfth of it (at least 5 minutes) are both at or above the threshold. 400 `SLO_REQUIRED`; 404 `SLO_NOT_FOUND`.

## Error tracking (JWT) — ADR-036

Under `/api/v1/organizations/{orgId}/errors`. Reading needs `telemetry.read`; triage needs `incident.manage`.

| Endpoint | Returns |
|---|---|
| `GET ?from&to&serviceId&projectId&status&q&sort&page&size` | Issues with occurrences in the period (default the last 24 h, ≤ 31 days, widened to whole hours): `{from, to, totals {unresolved, newIssues, regressed, events}, issues, total, page, size}`. `status` = `unresolved` (default), `resolved`, `ignored`, `all`; `q` searches title, type and place (≤ 200 chars); `sort` = `last_seen` (default), `events`, `first_seen`; `size` ≤ 100 (default 50). Each issue: `id, serviceId, serviceName, projectId, projectName, kind` (`exception`/`log`), `exceptionType, title, culprit` (top application frame or logger), `status, occurrences` (all time), `events` (in the period), `firstSeenAt, lastSeenAt, firstVersion, lastVersion, resolvedAt, regressedAt, regressions, isNew, assigneeId, assigneeName, trend` (24 counts over the period) |
| `GET /{id}?from&to` | `{issue, fingerprint, sampleMessage, sampleStackTrace, sampleTraceId, resolvedBy, resolvedByName, from, to, series, occurrences}`: hourly counts (default the last 7 days) and the 20 newest raw occurrences still kept (time, level, message, logger, trace and span ids). 404 `ISSUE_NOT_FOUND` |
| `PATCH /{id}` `{status?, assigneeId?, unassign?}` | Updated detail. Resolving records who and when; a resolved issue that happens again reopens by itself (regression). Audited `error_issue.updated`. 400 `INVALID_STATUS` / `ASSIGNEE_NOT_MEMBER` |

## Replay (JWT) — ADR-038

Under `/api/v1/organizations/{orgId}/replays`. Reading needs `incident.read`; starting, cancelling and deleting need `incident.manage`. Results are kept apart from live data: no alert is sent and no live anomaly, incident or statistic changes.

| Endpoint | Returns |
|---|---|
| `GET` | `{replays, limits {minMinutes: 15, maxHours: 72, keep: 20}}`: the 50 newest replays, newest first. Each: `id, from, to, projectId, projectName, serviceId, serviceName, sensitivity, status` (`queued`, `running`, `done`, `failed`, `cancelled`), `cancelRequested, minutesDone, minutesTotal, progress` (0–1), `summary` (null until done: `services, minutes, seriesEvaluated, seriesSkipped, skipReasons, anomaliesFound, incidentsFound, evaluationMinutes, historyMinutes, durationMs`), `error, createdAt, startedAt, finishedAt, createdByName` |
| `GET /{id}` | `{replay, incidents, otherAnomalies, note}`. Each incident: `id, projectId, projectName, title, summary, severity, startedAt, endedAt` (null: still unusual at the end of the period), `services, period, baseline, hypotheses` (as in an incident's analysis), `analysisError, anomalies`. Each anomaly: `id, incidentId, serviceId, serviceName, metric, scope, anomalyType, severity, observedValue, expectedValue, score, reason, detectedAt` (the replayed minute), `lastSeenAt, windowStart, windowEnd, endedAt, occurrences`. 404 `REPLAY_NOT_FOUND` |
| `POST` `{from, to, projectId?, serviceId?, sensitivity?}` | **202** + the queued replay; poll `GET /{id}` for progress. Times are rounded down to the minute; an end in the future becomes the newest complete minute. 400 `INVALID_PERIOD` / `PERIOD_TOO_SHORT` (under 15 minutes) / `PERIOD_TOO_LONG` (over 72 hours) / `INVALID_SENSITIVITY` (`low`, `medium`, `high`; default the server's) / `NO_DATA` (no requests or database calls in the period) / `SERVICE_NOT_IN_PROJECT`; 404 `PROJECT_NOT_FOUND` / `SERVICE_NOT_FOUND`; 409 `REPLAY_RUNNING` (one queued or running replay per organization). Audited `replay.created`. The newest 20 finished replays are kept |
| `POST /{id}/cancel` | The replay: a waiting one is cancelled at once, a running one stops at its next minute and keeps nothing. Audited `replay.cancelled` |
| `DELETE /{id}` | **204**; what it found goes with it. 409 `REPLAY_RUNNING` while it is queued or running. Audited `replay.deleted` |

A replay that needs the ML service while it is down ends `failed` with the reason. One whose server stopped is marked `failed` ("Interrupted") within two minutes.

## Deployments (JWT) — ADR-031

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /api/v1/organizations/{orgId}/deployments?serviceId&projectId&from&to&limit` | `telemetry.read` | Newest first; default the last 30 days, at most 400 days; `limit` 1–500 (default 100). Each: `id, serviceId, serviceName, projectId, version, previousVersion, environment, source` (`detected`/`api`/`manual`)`, description, commitSha, deployedAt, lastSeenAt, createdAt` |
| `POST /api/v1/organizations/{orgId}/services/{serviceId}/deployments` | `project.manage` | Body as the announcement (without `service`); **201**; audited `deployment.recorded` |
| `DELETE /api/v1/organizations/{orgId}/deployments/{deploymentId}` | `project.manage` | **204**; audited `deployment.deleted`. A detected version still running is recorded again within minutes |

Root-cause analysis checks deployments of each affected service from an hour before the problem began to its end (rule `recent_deployment`); a hypothesis then carries `version`, `previousVersion` and `commitSha`.

## Dependency map (JWT; permission `telemetry.read`) — ADR-033

`GET /api/v1/organizations/{orgId}/dependencies?from&to&projectId&serviceId` — default the last hour, at most 7 days.

- `nodes`: `id` (`service:<uuid>`, `database:<system>/<name>`, `external:<host>`, `messaging:<destination>`), `type` (`SERVICE`, `DATABASE`, `EXTERNAL`, `MESSAGING`), `name`, `serviceId`, `projectId`, `detail` (project name or database system).
- `edges`: `source`, `target`, `calls`, `callsPerMinute`, `errors`, `errorRate`, `p95Ms`, `avgMs` — measured on the calling side, busiest first.
- Built from spans: a CLIENT/PRODUCER span whose child SERVER/CONSUMER span belongs to another service is a service call; database CLIENT spans are database calls (named by `db.namespace`/`db.name`); anything else is named by `peer.service`, the messaging destination, `server.address`, the URL host (credentials and query removed) or the span name.
- With `projectId`: calls of the project's services and calls into them. With `serviceId`: only that service's callers and callees (404 for an unknown service). All live services appear, also without calls, when no filter is given.

## Retention (JWT) — Phase 17

Under `/api/v1/organizations/{orgId}/retention`. Reading needs `telemetry.read`; changing needs `org.manage`.

| Endpoint | Returns |
|---|---|
| `GET ?usage=true\|false` | Per data type: `dataType`, `label`, effective `retentionDays`, `defaultDays`, `custom`; with `usage=true` also stored `rows` (capped at 1,000,000, `rowsCapped`) and the `oldest` record. Types: `application_logs`, `distributed_traces`, `database_operations`, `telemetry_events` (default `PULSEOPS_RETENTION_RAW_DAYS`, 7), `api_metrics`, `metric_points` (`…_METRICS_DAYS`, 30), `anomalies` (ended and not linked to an incident), `alert_history` (resolved alerts and their deliveries) (`…_INTELLIGENCE_DAYS`, 365) |
| `PUT /{dataType}` `{retentionDays: 1–3650}` | Sets the organization's period (audited `retention.updated`) |
| `DELETE /{dataType}` | Back to the default (audited `retention.reset`) |
| `GET /status` | Cleanup job: enabled, last run, last success for this organization, and a generic error only when this organization's data could not be cleaned. Organization and row counts are platform-wide and therefore returned as 0 / empty |

The cleanup job runs hourly (`PULSEOPS_RETENTION_INTERVAL`), per organization under its tenant context, deleting at most 5,000 rows per statement. Incidents, their timelines and comments, and anomalies linked to incidents are never deleted by retention.

## Web API limits — Phase 17

All `/api/**` calls except ingestion: request bodies over `PULSEOPS_API_MAX_REQUEST_BYTES` (1 MiB) → 413 `PAYLOAD_TOO_LARGE` (declared size) or 400 (streamed); more than `PULSEOPS_API_RATE_PER_USER` (600) requests per minute per signed-in user → 429 `RATE_LIMITED` with `Retry-After: 60`. Responses carry `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer` and a `Permissions-Policy` disabling camera, microphone and geolocation.

## ML service (internal)

`POST {PULSEOPS_ML_URL}/v1/detect` with header `X-PulseOps-ML-Secret` — see `ml-service/README.md`. Not exposed to customers.

