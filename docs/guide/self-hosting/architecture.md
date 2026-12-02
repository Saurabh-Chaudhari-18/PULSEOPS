# Architecture

PulseOps is four programs and one database. It is designed to run comfortably on a single 8 GB machine and to grow onto bigger hardware without changing shape.

```text
 browsers and instrumented applications
                 │  http://localhost:8088, or your HTTPS proxy
                 ▼
   ┌────────────────────────────┐
   │ web          nginx          │  the web app; passes /api and /otlp on
   └──────────────┬─────────────┘
                  ▼
   ┌────────────────────────────┐        ┌─────────────────────────┐
   │ backend      Spring Boot    │──────► │ ml           FastAPI     │
   │ API, ingestion, jobs        │  HTTP  │ anomaly detection        │
   └──────────────┬─────────────┘        └─────────────────────────┘
                  │ JDBC
                  ▼
   ┌────────────────────────────┐
   │ postgres     PostgreSQL 16  │  all state, row-level security
   └────────────────────────────┘
```

## The components

| Component | Technology | Does | Memory limit (Docker) |
|---|---|---|---|
| **web** | nginx (unprivileged) | Serves the React web app, passes `/api` and `/otlp` to the backend, adds security headers. The only container with a published port. | 64 MB |
| **backend** | Java 21, Spring Boot 3.5 | Everything else: sign-in, organizations and permissions, ingestion, storage, the read APIs behind every screen, and the background jobs | 1 GB (heap 70% of it) |
| **ml** | Python, FastAPI, NumPy | Anomaly detection on the series the backend sends. Stateless: no database, no stored data. | 256 MB |
| **postgres** | PostgreSQL 16 | Every piece of state: accounts, settings, telemetry, incidents | 512 MB |

About 1.8 GB in total, which leaves room for your own applications on an 8 GB machine.

## Inside the backend

The backend is a **modular monolith**: one program, organised in modules with clear boundaries. There is no message broker and no service mesh; in-process queues and scheduled jobs do that work.

| Module | Responsibility |
|---|---|
| auth, user | Registration, email verification, sign-in, sessions, password reset |
| organization, rbac | Organizations, members, roles, permissions |
| project, service, integration, credential | Applications, services, connection status and guides, integration keys |
| ingest, otlp, processing | The REST and OTLP receivers, redaction, the queue, storage |
| monitoring, explore | API, runtime and database figures; log and trace search |
| anomaly, incident, rca | Detection, incidents, root-cause analysis |
| alert | Rules, channels, evaluation, delivery |
| analytics, deployment, topology | Organization-wide analytics, deployments, the dependency map |
| retention, audit | Data cleanup; the audit log |

## How data flows

1. **Ingestion.** A request arrives with an integration key. The key's hash identifies the organization, the payload is validated and redacted, and the batch is queued. The client gets its answer at once. See [How ingestion works](../send-data/how-ingestion-works.md).
2. **Processing.** Two worker threads store each batch: one-minute API aggregates with latency histograms, spans, logs, database calls and metric points.
3. **Detection**, every minute. For every service with recent data, the backend builds per-minute series (request rate, p95, error rate, database p95, pool use, and the busiest endpoints) and sends them to the ML service, which returns findings. See [Detection rules](../reference/detection-rules.md).
4. **Correlation.** Anomalies in the same application and time window join one incident. Incidents resolve themselves when their anomalies end.
5. **Root-cause analysis.** For new or grown incidents, signals during the problem are compared with the period before it, and evidence rules rank hypotheses. See [Root-cause rules](../reference/rca-rules.md).
6. **Alerts**, every minute. Rules are evaluated on the same figures the screens show; notifications go out by email, Slack or webhook, with retries.
7. **Retention**, every hour. Old data is deleted per organization and data type, in batches.

Every scheduled job first takes a **lease** in the database, so with several backend instances each job still runs on exactly one at a time.

## Tenancy and isolation

PulseOps is multi-tenant from the ground up: one installation can host many organizations that never see each other's data.

- **Membership is checked on every request**, from the database. A token carries only who you are, never what you can access, so removing a member works on their very next request.
- **PostgreSQL row-level security** is forced on every table that holds organization data. Each database connection is told which organization it is working for; a query that forgets its `WHERE organization_id = …` returns nothing instead of another organization's rows.
- The backend connects as `pulseops_app`, which is **not** a superuser and can't bypass row-level security.
- Non-members get **404**, not 403, so organization IDs can't be probed.

## Storage

Aggregates first: API requests are stored as one row per service, route, method, status class and minute, with a latency histogram, so charts over days stay fast. Raw spans, logs and database calls are kept for a configurable number of days and then deleted. Time columns use BRIN indexes, which are tiny and suit append-only data.

## The web app

React 19 with TypeScript and Material UI. The access token lives only in memory; the refresh token is an HttpOnly cookie the page's scripts can't read. Screens refresh themselves by polling (every minute for ranges up to 6 hours). Each screen loads on first use, so the first page appears quickly.

## Design principles

- **Explainable over clever.** Detection uses robust statistics (median and spread) rather than opaque models, and every finding says what changed in words. Root-cause hypotheses list their evidence and what argues against them.
- **Small hardware first.** Everything fits an 8 GB machine; nothing needs Kafka, Elasticsearch or a GPU.
- **Configured by environment variables only.** No addresses or secrets in code; the same images serve a laptop and a hosted service.
- **Fail closed.** Missing tenant context matches no rows; a missing secret stops startup rather than running insecurely.

The design decisions and their reasons are recorded in `docs/DECISIONS.md` in the repository.
