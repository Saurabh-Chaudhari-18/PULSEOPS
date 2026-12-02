# PulseOps — Architecture

This describes the system as built. Design decisions and their reasons are in [DECISIONS.md](DECISIONS.md) (ADR numbers below).

## 1. Shape

**Modular monolith** (Spring Boot 3.5, Java 21) + **stateless Python ML service** (FastAPI) + **React single-page app**, over one PostgreSQL 16 database. No message broker and no microservices in v1 (ADR-001/002).

```
Customer application
  ├─ OpenTelemetry Java agent ─► OTLP/HTTP protobuf ─┐
  ├─ OpenTelemetry SDKs ───────► OTLP/HTTP protobuf ─┤   /otlp/v1/{traces,logs,metrics}
  └─ any HTTP client ──────────► REST JSON ──────────┤   /api/v1/ingest/v1/events
                                                     ▼
                  ┌───────────────────────────────────────────────┐
                  │ PulseOps backend (Spring Boot)                │
                  │ ingestion: key → tenant → validate → redact → │
                  │   bounded queue → processing → storage        │
                  │ read models: monitoring, database, logs,      │
                  │   traces, analytics                           │
                  │ jobs (every minute / hour): detection →       │
                  │   correlation → RCA; alerts; retention        │
                  │ web API: auth, orgs, RBAC, incidents, alerts, │
                  │   settings, audit                             │
                  └───────┬──────────────────────────┬────────────┘
                          │ JDBC (RLS)               │ HTTP, shared secret
                          ▼                          ▼
                    PostgreSQL 16             ML service (FastAPI)
                    FORCE RLS on every        robust-statistics
                    tenant table              anomaly detection
                          ▲
  React app ── REST (TanStack Query, refetch every 1–5 min on live ranges) ── backend
```

In the Docker deployment an unprivileged nginx container serves the app and proxies `/api` and `/otlp` to the backend, so browsers and agents see a single origin (ADR-030).

## 2. Backend modules (packages under `com.pulseops`)

| Module | Responsibility |
|---|---|
| `auth`, `user` | Registration, verification, login, refresh-token rotation, password reset, profile |
| `organization`, `rbac` | Organizations, members, roles and permissions |
| `project`, `appservice`, `integration`, `credential` | Projects, services, integration status and guides, integration keys |
| `ingest`, `otlp`, `processing` | REST and OTLP receivers, redaction, queue, normalisation, storage (`TelemetryStore`) |
| `monitoring` | API, runtime and database read models; health rules |
| `explore` | Log search and histogram, trace search and assembly |
| `anomaly` | Detection job, ML client, anomaly storage and merge |
| `incident` | Correlation, incident lifecycle, comments, timeline, evidence |
| `rca` | Signal collection, root-cause rules, historical matching |
| `alert` | Rules, channels, evaluator, delivery with retries |
| `analytics` | Organization-wide traffic, rankings, incident statistics, reliability |
| `deployment` | Versions of each service: detected from telemetry, announced by pipelines, recorded by people |
| `slo` | Service level objectives, error budgets and burn rates (ADR-035) |
| `errors` | Error fingerprints and issues: grouping, counts, triage (ADR-036) |
| `replay` | Detection over a past period, kept apart from live data (ADR-038) |
| `topology` | Dependency map from spans |
| `retention` | Retention policies and the hourly cleanup job |
| `audit` | Append-only audit log |
| `common` | Configuration, security chains, tenancy, errors, web limits, mail, job leases |

**Rules:** each module exposes `api` (controllers, DTOs) and `service`; storage stays inside its module. No controller reaches into another module's repository. Parameterised SQL only.

## 3. Data flow

1. **Ingestion** (ADR-015/016/019): the key's SHA-256 hash is looked up under a hash-scoped RLS policy → tenant, project and service resolved → payload validated (size, structure, timestamps, IDs) → secrets redacted → **202 Accepted** → in-memory bounded queue (503 when full).
2. **Processing:** route templates (low cardinality), one-minute API aggregates with mergeable latency histograms, spans (deduplicated per tenant), logs, database calls, runtime metric points.
3. **Detection** (ADR-023/024/037), every minute: services with recent data are found via a transaction-local discovery policy; each service's series (requests, p95, errors, database p95, pool use, busiest endpoints) is built under its tenant, with the same time yesterday and a week ago, and sent to the ML service; findings are stored and merged by the backend.
4. **Correlation** (ADR-025): anomalies in the same project and time window join one active automatic incident; incidents auto-resolve when their anomalies end.
5. **Root-cause analysis** (ADR-027): for new or grown incidents, signals for the incident period are compared with the period before; ten rules (ADR-027, ADR-031) produce ranked hypotheses with bounded confidence; TF-IDF cosine similarity finds similar resolved incidents. Stored as recommendations; the timeline notes when the leading hypothesis changes.
6. **Alerts** (ADR-028), every minute: rules over the same read models or over incidents open and resolve firing episodes; deliveries go to email, webhook or Slack with retries.
7. **Retention** (ADR-029), hourly: per tenant and data type, in batches.
   Every scheduled job first takes a lease in `job_leases`, so it runs on one backend instance at a time (ADR-032).
8. **Deployments** (ADR-031): processing notes each batch's `service.version`; a new version (or a rollback after an hour's absence) becomes a deployment. Pipelines can announce deployments with their integration key. Root-cause analysis checks deployments around the problem's start; charts mark them.
9. **Error issues** (ADR-036): error lines get a fingerprint when stored; after the batch, its issues and hourly counts are updated in a separate transaction.
10. **Service levels** (ADR-035): on request, good and bad requests of each objective are counted from the API aggregates; burn-rate rules are evaluated with the other alerts.
11. **Replay** (ADR-038), on request: a background thread reads a past period once per service, sends the ML service each minute's series as live detection would have, follows the live anomaly and incident rules in memory, analyses each incident found, and stores the results in their own tables.
12. **Dependency map** (ADR-033): on request, spans of the period are aggregated into service-to-service, database, queue and external edges.
13. **Dashboard:** REST with keyset pagination for lists; the web app refreshes live time ranges by polling (no server push in v1).

## 4. Tenancy

The JWT carries only the user's identity. Organization membership and permissions are resolved from the database on every request; non-members get 404 (ADR-009). Every pooled connection checkout sets `app.current_org_id` and `app.current_user_id`, and PostgreSQL **FORCE ROW LEVEL SECURITY** applies to every tenant table as the backstop (ADR-006). The application role `pulseops_app` owns the schema (so Flyway can migrate it) but is not a superuser and has no `BYPASSRLS`, so `FORCE` still binds it. Background jobs act on one tenant at a time through `TenantContext`, and see across tenants only through narrow, read-only, transaction-local discovery policies.

## 5. Telemetry storage

Aggregates first (ADR-007): `api_metrics` per service, route, method, status class and minute with count, errors and a latency histogram. Raw spans, logs, database calls, events and metric points are kept for a configurable number of days and deleted by the retention job; time columns use BRIN indexes. Storage sits behind `TelemetryStore`, so a columnar store could replace PostgreSQL for raw data later.

## 6. ML service

Stateless FastAPI service with no database access (ADR-024). `POST /v1/detect` takes per-minute series and returns findings; `GET /health` is unauthenticated for container health checks. Detection uses robust statistics over NumPy — median and MAD baselines, robust z-scores, minimum practical changes per metric (ADR-023) — chosen over model-based methods for explainability and to fit an 8 GB machine. Requests are authenticated with a shared secret and bounded in size. Historical incident similarity (TF-IDF) runs in the backend, next to the data it reads.

## 7. Frontend

React 19 + TypeScript, MUI 7, TanStack Query 5, React Router 7 (ADR-026). The access token lives only in memory; the refresh token is an HttpOnly cookie scoped to `/api/v1/auth`, and refreshes are serialised across tabs with Web Locks. Navigation and actions follow the permissions the backend reports for the current organization. Charts never draw missing data as zero and always offer a table view; health colours always come with words. Each screen is a separate code chunk loaded on first use; a failed or outdated chunk shows a recovery screen instead of a blank page. Sign-in and sign-out are broadcast to the other open tabs (BroadcastChannel, no data in the messages), so signing out anywhere clears every tab (ADR-034).

## 8. Deployment

One codebase, configured entirely by environment variables:
- **dev-lite:** PostgreSQL, backend, ML service and the Vite dev server run natively (no Docker needed) — [DEVELOPMENT.md](DEVELOPMENT.md).
- **Docker Compose (self-hosted, and the template for SaaS):** `postgres`, `backend`, `ml`, `web`, with health checks and memory limits — [DEPLOYMENT.md](DEPLOYMENT.md).
- **CI:** GitHub Actions builds and tests all three components, verifies migrations and RLS, audits npm dependencies, and builds the images; Dependabot proposes updates weekly.
