# PulseOps — Architecture Decision Records

Short, dated records of decisions that shape the system. Newest last.

---

## ADR-001 — Modular monolith + separate ML service (2026-11-20)

**Decision:** One Spring Boot application organized as strictly separated packages per module (`com.pulseops.<module>`), plus one Python FastAPI ML service. No other services in v1.

**Why:** 8 GB RAM development machine; microservices add operational cost without benefit at this scale. Module boundaries (api / service / repository / domain per module, no cross-module repository access) keep future extraction possible.

## ADR-002 — Single Maven module, not multi-module (2026-11-20)

**Decision:** `backend/` is a single Maven module; module boundaries are enforced by package convention (and ArchUnit tests in Phase 17), not by Maven modules.

**Why:** Multi-module Maven multiplies build time and memory on constrained hardware. Package-level boundaries deliver the same discipline for a monolith this size.

## ADR-003 — Flyway with plain SQL migrations (2026-11-20)

**Decision:** Versioned plain-SQL Flyway migrations in `backend/src/main/resources/db/migration` (canonical copy; `database/migrations` symlink-free mirror is NOT kept — single source of truth in backend resources, referenced from docs). `ddl-auto=validate` everywhere; never `create`/`update` in production.

**Why:** Plain SQL is reviewable, uses PostgreSQL features directly (RLS, partial indexes, JSONB), and keeps one source of truth.

## ADR-004 — BCrypt for password hashing (2026-11-20)

**Decision:** BCrypt (strength 12) via spring-security-crypto, not Argon2.

**Why:** Spec allows either. Argon2 in Spring requires the BouncyCastle dependency; BCrypt is built in → one fewer dependency, well-audited. Revisit if threat model changes.

## ADR-005 — JWT access tokens + rotating opaque refresh tokens (2026-11-20)

**Decision:** Short-lived (15 min) HMAC-signed JWT access tokens validated by Spring's OAuth2 resource server (Nimbus, already on the classpath). Refresh tokens are opaque 256-bit random values, stored **hashed** (SHA-256) in `refresh_tokens`, rotated on every use, with reuse detection → revoke the whole chain.

**Why:** Resource-server validation avoids a custom filter chain and an extra JWT library. Opaque rotating refresh tokens allow server-side revocation; storing only hashes means a DB leak does not leak usable tokens.

## ADR-006 — Tenant isolation: application checks + PostgreSQL RLS (defense in depth) (2026-11-20)

**Decision:** Every tenant-owned table carries `organization_id`. The backend always filters by the authenticated organization. Additionally, RLS (`ENABLE` + `FORCE ROW LEVEL SECURITY`) is applied with policies bound to `current_setting('app.current_org_id')`, set per transaction by the backend. The application connects as a dedicated `pulseops_app` role that is **not** the table owner.

**Why:** A missed `WHERE organization_id = ?` must fail closed, not leak another tenant's data. FORCE covers the table-owner edge case.

## ADR-007 — Telemetry storage: aggregates in PostgreSQL, raw data bounded (2026-11-20)

**Decision:** API metrics are stored pre-aggregated per (service, route template, method, status class, 1-minute bucket). Raw events/logs/spans go to bounded tables with BRIN time indexes and retention cleanup jobs. A `TelemetryStore` interface isolates storage so ClickHouse can be introduced later without touching processing logic.

**Why:** Unlimited raw telemetry in relational tables does not scale and the spec forbids it; aggregation answers the dashboard queries cheaply.

## ADR-008 — Pinned framework versions pending first online build (2026-11-20)

**Decision:** Spring Boot pinned at 3.5.6 / Java 21; frontend pinned at React 19 / Vite 7 / MUI 7 / Recharts 3 / React Router 7 / TanStack Query 5. To be re-verified (and bumped to latest stable) at the first build once registry access is enabled.

**Why:** Registries are currently unreachable from the build workspace; versions chosen from last-known stable lines.

## ADR-009 — Tenant context applied per pooled-connection checkout; user-scoped RLS (2026-11-21)

**Decision:** A `DataSource` wrapper (`TenantAwareDataSource`) runs `set_config('app.current_org_id', …, false), set_config('app.current_user_id', …, false)` on **every** connection checkout, writing empty strings when no context is bound. V9 adds permissive policies so a user context alone can read *its own* memberships and the organizations it actively belongs to.

**Why:** Session-level settings overwritten on every checkout cannot leak between pooled requests (verified with a single-connection pool test). `SET LOCAL` per transaction would need hooks in every transaction path, including JdbcTemplate outside JPA. The user-scoped policies are required because membership must be checked *before* an organization context exists. Rule that follows: the tenant context must be bound before a transaction opens (the interceptor does this; organization creation binds the new org's ID first).

## ADR-010 — Application-assigned UUIDs (2026-11-21)

**Decision:** Entities get `UUID.randomUUID()` in Java (`BaseEntity` implements `Persistable` for correct INSERT semantics); DB defaults remain for SQL-side inserts.

**Why:** Creating an organization under RLS requires knowing its ID before the INSERT so the tenant context can be bound to it.

## ADR-011 — Refresh token in an HttpOnly SameSite=Strict cookie (2026-11-21)

**Decision:** Access token in the JSON body (kept in memory by the SPA); refresh token only in an HttpOnly, Secure, SameSite=Strict cookie scoped to `/api/v1/auth`, plus a required custom header on cookie endpoints.

**Why:** XSS cannot read the long-lived credential; CSRF is blocked by SameSite plus the preflight-gated header; no CSRF token machinery is needed for bearer-authenticated API calls.

## ADR-012 — Membership and permissions resolved per request (2026-11-21)

**Decision:** JWTs carry only the user ID. Each organization-scoped request resolves membership + permissions with one indexed query.

**Why:** Removing a member or changing a role takes effect immediately instead of after token expiry; tokens stay small. Cost: one query per request (cacheable later if profiling shows need).

## ADR-013 — Offline verification method while registries are blocked (2026-11-21)

**Decision:** Until Maven can run, Java code is verified by (1) a javac-parser syntax check over all sources, (2) full javac attribution without dependencies, filtering out errors caused purely by absent external libraries, and (3) executing every embedded SQL statement against PostgreSQL 16 under the same tenant contexts the code sets. Unit tests are written but have **not been executed**.

**Why:** Gives real evidence about our own code (syntax, cross-class types, SQL, RLS behaviour) without claiming more than was verified. Spring/Hibernate API usage is only validated by the first real build.

## ADR-014 — Mergeable fixed-bucket latency histograms (2026-11-21)

**Decision:** Each `api_metrics` minute row stores a 25-bucket latency histogram (`duration_buckets bigint[]`, bounds 1 ms … 60 s + overflow) alongside count/sum/min/max. Concurrent writes and time-range queries merge histograms by element-wise addition (`pulseops_histogram_add` / `pulseops_histogram_sum`); p50/p95/p99 are computed from the merged histogram with linear interpolation.

**Why:** Percentiles cannot be averaged across minutes or across partial flushes; any dashboard showing "p95 over the last hour" from per-minute p95s would be wrong. Bucketed histograms (the Prometheus approach) are exactly mergeable, cheap, and their error is bounded by bucket width. The stored `p50_ms/p95_ms/p99_ms` columns stay unused (nullable) in v1.

## ADR-015 — Credential lookup via hash-scoped RLS policy (2026-11-21)

**Decision:** Ingestion authenticates a key by binding its SHA-256 hash as the transaction-local setting `app.credential_hash`; a SELECT-only policy reveals exactly the credential row with that hash. After the row identifies the organization, all further work runs under that organization's tenant context.

**Why:** Keeps FORCE RLS on `integration_credentials` with no bypass role or SECURITY DEFINER escape hatch. Seeing a row requires possessing its plaintext key; the setting cannot leak because it is transaction-local.

## ADR-016 — Bounded in-memory processing queue, at-most-once (2026-11-21)

**Decision:** Validated batches go into an `ArrayBlockingQueue` (default 200 batches) drained by a small worker pool (default 2). A full queue returns 503 with `Retry-After`. Graceful shutdown drains for up to 20 s.

**Why:** The spec forbids Kafka in v1 and targets 8 GB machines. A bounded queue gives back-pressure and predictable memory. Trade-off: batches queued during a crash are lost (documented in KNOWN_ISSUES); a durable outbox table or a broker can replace the queue behind `TelemetryProcessor.submit` later.

## ADR-017 — Validation before acknowledgement; services never auto-created (2026-11-21)

**Decision:** Authentication, scope resolution and full event validation happen synchronously; only valid batches get 202. Telemetry naming an unknown service is rejected (404 `UNKNOWN_SERVICE`) rather than creating it.

**Why:** Clients get precise, actionable errors at send time instead of silent drops later. Auto-creating services from telemetry would let a misconfigured or compromised sender pollute a tenant's service catalog and bypass the project's management permissions.

## ADR-018 — Span uniqueness is per tenant (2026-11-21)

**Decision:** V11 replaces `UNIQUE (trace_id, span_id)` on `distributed_traces` with `UNIQUE (organization_id, trace_id, span_id)`, and span inserts use `ON CONFLICT … DO NOTHING`.

**Why:** Trace and span IDs are chosen by the sender. With a global constraint, one tenant could pre-register another tenant's IDs (or two tenants could collide by accident), causing the victim's spans to be rejected — a cross-tenant denial of service and a timing side-channel on RLS-hidden rows. Scoped to the tenant, exporter retries are still idempotent for spans. Other derived rows (request metrics, DB operations, exception logs) are not deduplicated on retry; that is accepted because OTLP exporters only retry on 429/503/network errors, where the original request was not queued.

## ADR-019 — OTLP/HTTP protobuf receiver design (2026-11-21)

**Decision:** Implement only OTLP/HTTP with binary protobuf (the OpenTelemetry Java agent's default and supported by every SDK and the Collector), using the published `io.opentelemetry.proto:opentelemetry-proto` bindings. Protobuf reading is confined to `OtlpDecoder`; all interpretation (attribute limits and redaction, SQL sanitizing, span → request/DB/exception derivation, severity mapping, metric downsampling) lives in a protobuf-free `otlp.mapping` package. Decoded items become per-service `IngestBatch`es on the same bounded queue and `TelemetryStore` as REST. Per-item problems are reported through OTLP `partial_success`; errors use a hand-encoded `google.rpc.Status` (two fields; avoids the common-protos dependency).

**Why:** gRPC would add Netty/grpc-java and a second port for little gain at this scale; OTLP/JSON is rarely used by agents. Keeping interpretation protobuf-free made it verifiable without a Maven build (ADR-013) and keeps protocol and semantics separable. Metrics are downsampled to one-minute aggregates at ingestion because raw OTLP metric streams (every instrument × attribute set × export interval) would dominate storage on an 8 GB/self-hosted target; the cost is that histogram bucket shapes are not kept (count/sum/min/max only), documented in KNOWN_ISSUES.

## ADR-020 — Monitoring read model and default health rules (2026-11-23)

**Decision:** Monitoring APIs aggregate `api_metrics` on the fly per request (SQL `GROUP BY` + `pulseops_histogram_sum`), computing percentiles in Java from the merged histogram. Windows are aligned to steps of 1 min–1 day, capped at 31 days and ≤ 1440 points. Service health uses fixed defaults taken from the specification's alert examples — CRITICAL at ≥ 5 % server errors or p95 ≥ 1000 ms, WARNING at ≥ 1 % or ≥ 500 ms — and is not judged below 20 requests. Only 5xx count as errors; 4xx are shown separately.

**Why:** At the target scale (one-minute rows, a few dozen routes per service) on-the-fly aggregation over the `(service_id, bucket_start)` index is fast enough and always consistent with ingestion, so no rollup tables or caches are needed yet (revisit if 30-day queries exceed ~1 s). The health label is a transparent, documented rule with reasons attached, so users see *why* a service is flagged; learned baselines (Phase 12) and user-defined alert rules (Phase 15) will refine it rather than replace this explanation. Treating 4xx as client behaviour avoids flagging services for users' 404s.

## ADR-021 — Database monitoring over raw calls (2026-11-23)

**Decision:** Database monitoring queries `database_operations` directly (one row per call) and computes exact percentiles with `percentile_cont`, rather than pre-aggregating into histograms like `api_metrics`. Query shapes are grouped by (system, operation type, sanitized statement, table). Database health uses the HTTP error thresholds but tighter latency ones (p95 warning 200 ms, critical 1000 ms). Connection-pool gauges are read from OTLP metric points under both the stable (`db.client.connection.*`, `db.client.connection.state`) and older experimental (`db.client.connections.*`, `state`) names, because the Java agent emits the older names unless the stable database conventions are opted in.

**Why:** Raw rows are already stored for drill-down (each call keeps its trace ID, so the slowest call of a query links to its trace), and at the target scale exact percentiles over a time-bounded index range are affordable and more trustworthy than bucket estimates. A per-query p95 of 200 ms is already a strong signal because one request may run several queries. If retention or volume grows (KNOWN_ISSUES #27), add a per-minute rollup like `api_metrics` without changing the API.

## ADR-022 — Logs and traces explorer: keyset pagination, trace assembly at read time (2026-11-23)

**Decision:** Log and trace lists are ordered newest first and paginated with an opaque keyset cursor (last row's time and ID), not offsets. Traces are assembled at read time from `distributed_traces`: a trace matches when any of its spans falls in the window (optionally for one service) and is summarised over **all** its spans in the organization; the root is the span without a parent (else the earliest span, flagged `complete=false`). A trace view orders spans depth-first by start time; spans whose parent never arrived are shown as orphan roots rather than dropped. Message search is a case-insensitive substring match.

**Why:** Telemetry is append-heavy, so offset pages shift while a user reads them; keyset cursors are stable and use the time indexes. Storing only spans (no separate trace table) keeps ingestion simple and idempotent (ADR-018) and avoids reconciling partial traces whose spans arrive from several services at different times. Substring search needs no extra infrastructure; a trigram or full-text index can be added later if log volume demands it (KNOWN_ISSUES #29).

## ADR-023 — Anomaly detection by robust statistics with practical-significance guards (2026-11-23)

**Decision:** The ML service judges each per-minute series by comparing the median of the newest minutes (default 5) with a robust baseline of the preceding history (default 175 minutes): centre = median, spread = 1.4826 × MAD floored by per-metric absolute and relative minimums, score = robust z. A finding additionally needs a change that matters (e.g. p95 ≥ 50 ms and ≥ 1.5× above usual; error rate ≥ 2 points with ≥ 5 failed requests; request-rate drop to ≤ 50 % from ≥ 0.2 req/s; connection-pool use ≥ 50 % — added 2026-11-24 after a live 0 % → 20 % finding), at least 30 usable baseline minutes, and minutes backed by enough requests. Severity follows the size of the change. Every finding carries a sentence explaining it. Dependencies: numpy, FastAPI, pydantic only.

**Why:** Operators must trust and understand alerts, and the product must run on an 8 GB machine at zero cost. Median/MAD resists the outliers that poison mean/standard-deviation baselines; the evaluation-window median ignores single bad minutes; the guards stop near-constant small services from alarming on tiny wobbles. Model-based methods (isolation forests, forecasting with seasonality) can be added behind the same API when there is labelled history to validate them against; until then a transparent rule set is the honest choice. Limits: no daily/weekly seasonality, and a change that persists for more than ~half the history becomes the new baseline (KNOWN_ISSUES #31).

## ADR-024 — Stateless ML service fed by a backend job; anomalies stored by the backend (2026-11-23)

**Decision:** The backend owns data and scheduling: every minute a job finds services with recent telemetry (a SELECT-only RLS policy on `integration_connections` opened by the transaction-local `app.discovery` setting, as with V10's credential lookup), builds each service's series under that tenant's context (service-level and the 10 busiest endpoints: request rate, p95, error rate; database p95; connection-pool utilisation), sends them to the ML service (shared-secret header, 200 series per request), and upserts findings into `anomalies` (one active row per service × metric × scope; worse severity and higher score win; occurrences counted). Active anomalies not seen for 10 minutes are resolved. The ML service holds no data and no database credentials.

**Why:** Keeping tenant data behind the backend's RLS means the Python service cannot leak across tenants even if compromised, needs no database access, and can be scaled or replaced independently. Merging repeats prevents a single sustained problem from producing one anomaly per minute, which is what makes the later incident correlation (Phase 13) tractable.


## ADR-025 — Incident correlation by project with one active automatic incident (2026-11-24)

**Decision:** After every detection run, the backend correlates new (unlinked, open) anomalies per organization and project. A project has at most one active automatic incident (`dedup_key = auto:project:<id>`, enforced by the partial unique index from V5); new anomalies join it, or open one when at least two arrive together or one is high/critical — a lone low/medium finding stays an anomaly. The incident's severity is raised to the worst linked anomaly and never lowered automatically; its title (problem family in order of urgency: error rate › traffic drop › latency › connection pool › traffic spike, plus "with slow database") and its summary (one line per anomaly, worst first, with the reason) are regenerated only while the incident is `open` and nobody has acted on it. When all linked anomalies have ended, an `anomalies_recovered` event is recorded once and an incident still `open` is resolved automatically; an incident a person has moved to investigating/acknowledged is left for them to close. Every automatic step writes a timeline event with a null actor. Evidence (logs, slow and failing traces, slow statements) is gathered at read time from the existing explorers for the incident's period instead of being copied.

**Why:** The live slow-database test produced four simultaneous anomalies for one root problem; operators need one incident with the evidence attached, not four alerts. Grouping by project is simple, explainable and matches how teams own services; it is a deliberate first step (two unrelated problems in one project at the same time share an incident — KNOWN_ISSUES #35). Never overwriting human edits, never lowering severity automatically and never auto-resolving an incident someone is working on keep people in control. Reading evidence live keeps storage small and always consistent with retention.

## ADR-026 — Web app: same-origin API, in-memory access token, instrument-style design system (2026-11-24)

**Decision:** The React app (Vite, MUI 7, TanStack Query 5, React Router 7) calls the API at the same origin: in development Vite proxies `/api` to the backend; in deployment a reverse proxy will serve both (Phase 18). The access token is kept only in memory; the session survives reloads through the HttpOnly refresh cookie (`/auth/refresh` with the `X-PulseOps-Client` header), and a 401 triggers one shared refresh and a single retry. An unreachable server is reported as "cannot reach the server", not as a sign-out. Server state lives in TanStack Query (client errors are not retried); browser storage holds only the last-used organization. Permissions come from `GET /organizations/{id}/access` and only hide or disable controls — the backend remains the authority. Design tokens: ink sidebar, cool grey canvas, flat bordered panels without shadows or gradients, cobalt as the single action colour, green/amber/red reserved for health and always paired with a word; IBM Plex Sans for the interface and IBM Plex Mono only for machine text (keys, endpoints, code); one orchestrated animation (the pulse trace on the sign-in screens), disabled under reduced motion. Fonts are bundled through `@fontsource` (no runtime calls to a font CDN, so self-hosted installs work offline).

**Why:** Same-origin avoids CORS and keeps the SameSite=Strict refresh cookie working without loosening it; keeping the access token out of storage limits what an injected script could steal. An operations tool is read under pressure: colour that only ever means health, and status that is never colour alone, make the state of a system legible at a glance and accessible.

## ADR-027 — Rule-based root-cause hypotheses with bounded confidence; TF-IDF incident matching (2026-11-29)

**Decision:** Root-cause analysis runs in the backend as explainable rules over signals collected for the incident's period and an equally long baseline before it (30 min – 6 h): request rate/errors/p95, database p95/errors/share of request time and the dominant statement, connection-pool peak and waiting requests, JVM CPU and heap peaks, outbound (non-database) client calls by name, and warning/error log lines grouped by message shape (numbers, IDs and quoted values removed). Nine rules (slow database, pool exhaustion, database errors, slow dependency, failing dependency, application errors, traffic surge, CPU/memory saturation, traffic drop) each need a primary signal, then gain confidence for every independent supporting observation and lose some for each that argues against them; confidence is capped at 0.9 and hypotheses under 0.25 are dropped, leaving at most four, or a 0.15 "no single cause stands out" fallback. Every hypothesis lists its observations (with the numbers), counter-observations, troubleshooting steps and references to traces, the statement, the log message or the dependency. Similar incidents are found with TF-IDF (sublinear TF, smoothed IDF) and cosine similarity over the text of resolved/closed incidents of the last year — title, summary, resolution notes, linked anomaly metrics and their stored hypotheses — so a match brings its resolution notes ("how it was fixed last time"). Results are stored as `incident_recommendations` and recomputed by the detection job when an incident gains anomalies, or on request. Signal reads run outside any surrounding transaction so a missing signal cannot abort the others.

**Why:** The spec asks for evidence-driven hypotheses that never claim a confirmed cause. Rules over the same read models the dashboards use are explainable and testable (each observation can be checked on screen), need no training data, and cost a handful of indexed queries per incident. TF-IDF needs no model download and works well on short, domain-specific texts; pgvector embeddings remain a later option.

## ADR-028 — Alerting: minute evaluator over the dashboard read models, firing episodes, adapter-based delivery with SSRF guard (2026-11-29)

**Decision:** A scheduled evaluator (every 60 s, `PULSEOPS_ALERTS_*`) finds organizations with enabled rules through a discovery policy (as in V12) and, per organization under its tenant context, measures each rule for every service in scope over the rule's window ending at the last complete minute, using the same API and database summaries as the dashboards. A breach opens one *firing* alert episode per rule × service (× incident for `incident_opened`), enforced by a partial unique index with `NULLS NOT DISTINCT`; while it lasts the value is updated, and when the condition clears it is resolved. Rate and latency rules are not judged below the rule's minimum traffic, so a quiet night neither fires nor falsely resolves. Every transition queues one notification per enabled channel of the rule; delivery happens after the transaction through adapters (email via the existing mail port, generic JSON webhook, Slack incoming webhook), is recorded per attempt and retried up to 3 times within 24 hours. Webhook targets are validated when saved and their resolved addresses checked before every call; redirects are not followed; the API shows only scheme and host of URLs.

**Why:** One evaluation model for dashboards and alerts means an alert can always be explained by what the service page shows. Episodes instead of per-minute alerts avoid notification storms. Adapters keep paid providers optional (spec), and new channels add one case. In SaaS, tenant-controlled URLs are an SSRF vector into the platform's network, hence the address checks; self-hosted operators can open them deliberately.

## ADR-029 — Retention by data type with batched per-tenant deletes; per-user API limits (2026-11-29)

**Decision:** Retention is defined per data type in three groups — raw telemetry (logs, spans, individual database calls, REST events; 7 days), per-minute metrics (30 days), and ended intelligence (anomalies not linked to an incident, resolved alerts; 365 days) — configurable per installation (`PULSEOPS_RETENTION_*`) and per organization (`data_retention_policies`, 1–3650 days). An hourly job lists organizations through a discovery policy (as for detection and alerts) and deletes expired rows organization by organization under its tenant context, at most 5,000 rows per statement and 200 statements per type per run. Incidents and anything linked to them are kept. The web API additionally limits request bodies (1 MiB) and requests per signed-in user (600/min), keyed by the authenticated user ID after JWT validation, and adds Referrer-Policy and Permissions-Policy headers.

**Why:** Raw telemetry dominates storage (spec: no unlimited raw telemetry in relational tables); short raw retention with longer aggregates keeps dashboards and history while bounding growth on small machines. Batched deletes keep transactions and locks short; tenant-by-tenant work keeps RLS in force even for maintenance. Keeping incident-linked evidence preserves postmortems. Per-user API limits protect shared SaaS capacity from one runaway client without punishing others; the limits are configuration so load tests and large self-hosted installs can raise them.

## ADR-030 — Docker Compose deployment behind one nginx origin; CI on GitHub Actions (2026-11-29)

**Decision:** The self-hosted stack is four containers — `postgres:16-alpine` (data volume, first-start script creating the non-superuser `pulseops_app` role and database), `backend` (multi-stage Maven build, Temurin 21 JRE on Alpine, non-root, heap sized from the container limit), `ml` (existing slim Python image, non-root), and `web` (Vite build served by unprivileged nginx, which also proxies `/api` and `/otlp`). Only `web` publishes a port, bound to `127.0.0.1` by default; TLS is left to a proxy in front (Caddy example). nginx overwrites `X-Forwarded-For` and accepts a forwarded client address only from a configured proxy range; the backend runs with `forward-headers-strategy=native` because its only client is nginx. Secrets come from `deployment/.env` and are required (`${VAR:?}`); SMTP settings come from an optional `smtp.env` so that an empty `SPRING_MAIL_HOST` never enables mail. Memory limits total about 1.8 GB. CI (GitHub Actions) runs migrations with RLS checks, backend tests against a real PostgreSQL service, ML tests, frontend typecheck/tests/build, `npm audit`, Compose validation and image builds; Dependabot proposes updates weekly.

**Why:** A single origin keeps the refresh cookie `SameSite=Strict` and removes CORS from production; publishing one port on loopback means a fresh install is never accidentally exposed over plain HTTP. Building from source in the images keeps one codebase for SaaS and self-hosted without a registry or paid service. Overwriting forwarded headers closes the rate-limit bypass that appending would allow when traffic arrives through Docker's gateway.

## ADR-031 — Deployments: detected from telemetry, announced by pipelines, used by root-cause analysis (2026-12-01)

**Decision:** A `deployments` table records when each version of a service went live. Versions are detected from OpenTelemetry's standard `service.version` resource attribute during processing; pipelines can announce deployments with the integration key they already use for telemetry (`POST /api/v1/ingest/v1/deployments`); people can record or delete one in the web app. Detection treats a version as newly deployed when it was never seen, or when it reappears after more than an hour's absence while another version is current; both versions reporting during a rolling update is not a deployment. Each instance refreshes `last_seen_at` at most every 5 minutes per version, under a per-service advisory lock. Deployments appear as dashed markers on service charts, and the rule `recent_deployment` (confidence 0.45 within 15 minutes of the problem's start, 0.3 up to an hour before; +0.1 each for more server errors, slower requests and a never-seen error message; −0.1 when nothing measurable changed, −0.1 when traffic also changed sharply) adds a hypothesis with the versions and commit.

**Why:** "What changed?" is the first question in most incidents, and a deployment is its most common answer. Using `service.version` needs no new integration: the Java agent and every OpenTelemetry SDK can report it. The pipeline endpoint covers apps that do not report a version and adds commit ids. The confidence stays moderate because a deployment at the same time is correlation; the steps say to roll back only when impact is serious and to follow the other hypotheses if the rollback does not help.

**Rejected:** inferring deployments from process restarts (restarts happen for many reasons); treating every version change as a deployment (rolling updates would flood the history).

## ADR-032 — Background jobs run on one instance at a time via a lease table (2026-12-01)

**Decision:** Detection, alert evaluation, retention and token cleanup take a row in `job_leases` before each scheduled run (`INSERT … ON CONFLICT DO UPDATE … WHERE expired OR same holder`). The instance that ran a job keeps the lease for 1.5 intervals afterwards, so it stays in charge; another instance takes over once the lease expires. A run that dies holds the lease for at most 10 intervals (10 minutes to 2 hours). Manual and test runs (`runOnce`) are not leased.

**Why:** with several backend instances each job ran everywhere: duplicate notifications, over-counted anomaly occurrences (KNOWN_ISSUES #32). A lease row needs no extra infrastructure and, unlike a session advisory lock, holds no pool connection for the length of a run (the pool is 10 connections by default).

## ADR-033 — Dependency map from spans, measured on the calling side (2026-12-01)

**Decision:** `GET /dependencies` aggregates spans in the requested window (≤ 7 days): CLIENT/PRODUCER spans whose child SERVER/CONSUMER span belongs to another monitored service become service-to-service edges; database CLIENT spans become database edges; other outgoing spans become external or queue edges named by `peer.service`, destination, `server.address` or URL host. Calls are measured on the caller's side (what the caller experienced, including network time). The web app lays nodes out in columns by call depth, with databases and external systems last, and always offers a table view.

**Why:** the spans are already stored; no extra agent configuration is needed. Measuring at the caller keeps the edge comparable for monitored and unmonitored targets alike. Columns by depth read well for the typical acyclic architecture and stay legible with cycles (drawn below), without a heavy graph-layout library.

**Limits:** asynchronous consumers linked to producers only by span links (not parent/child) appear as queue edges, not service edges; very large maps (hundreds of services) need filtering by project or service.

## ADR-034 — Web app: screens loaded on demand, quick search, tabs kept in step (2026-12-01)

**Context.** The web app shipped as one bundle, so the first visit downloaded every chart and table. Signing out in one tab left other tabs showing the organization's data, with a working access token, for up to 15 minutes. Finding a service meant going through Applications.

**Decision.** Each screen is a lazily loaded route (React Router `lazy`); a thin bar shows while one downloads, and a route error screen offers a reload, recognising the "module not found" errors of a tab opened before an upgrade. Tabs announce sign-in and sign-out on a `BroadcastChannel` carrying only the word `signedIn` or `signedOut`; a tab that hears `signedOut` forgets its token and cached data, and a tab that hears `signedIn` restores or re-checks its session (clearing cached data if the user changed). Quick search (Ctrl+K or `/`) matches screens, active services and applications on the client from data the person may already read. Route `handle`s name each screen for the tab title and a polite screen-reader announcement; focus moves to the main content on a new screen.

**Consequences.** Browsers without `BroadcastChannel` fall back to the previous behaviour (tabs learn at their next request). The sidebar polls active incidents and open anomalies once a minute per open tab — two small requests.

## ADR-035 — Service level objectives and error budgets from the API aggregates (2026-12-02)

**Decision:** An SLO (`slos` table) states the share of a service's requests, or one endpoint's, that must be good over a rolling 7, 14, 28 or 30 days: *availability* (not answered 5xx) or *latency* (no slower than a threshold). Good and bad requests are counted from `api_metrics`; a latency threshold must be a bound of the latency histogram (ADR-014), so "within 500 ms" is an exact count. The error budget left is `1 − bad / ((1 − target) × valid)`; the burn rate over a period is `(bad / valid) / (1 − target)`. Status: *budget spent* at ≤ 0 left, *at risk* below 25% left or burning ≥ 14.4× over the last hour or ≥ 6× over six hours, otherwise *healthy*. Health figures are cached for a minute per SLO. Burn-rate alerting is an alert-rule metric (`slo_burn_rate`, with `slo_id`): it fires when the rate over the rule's window **and** over a twelfth of it (at least 5 minutes) are both at or above the threshold. `POST /slos/{id}/recommended-alerts` adds the SRE workbook pair: 14.4× over 1 h (high) and 6× over 6 h (medium).

**Why:** objectives and budgets are how teams agree what "reliable enough" means; they turn many noisy thresholds into one question (are we spending the budget faster than we can afford?). The data already exists, so SLOs cost no new storage. Multi-window burn-rate alerts page early on fast burns, catch slow leaks, and resolve soon after the burning stops — fewer false pages than threshold alerts.

**Limits:** the window cannot be longer than `api_metrics` retention (30 days by default); 30-day figures over busy services read many minute rows (cached; rollups planned with ADR-020's note). No calendar-month windows, no request-based SLOs across several services, no SLO on custom metrics yet.

## ADR-036 — Error tracking: error lines grouped into issues at ingestion (2026-12-02)

**Decision:** Every ERROR or FATAL log line — exceptions recorded on spans, OpenTelemetry log records, REST error events — gets a fingerprint as it is stored (`application_logs.fingerprint`): SHA-256 (first 16 bytes) of the exception type and its top three *application* stack frames (JVM, framework and library frames skipped; line numbers dropped; Java, .NET, Node and Python stacks understood), or of the type and the message's shape when there is no stack, or of the logger and the message's shape for a plain error line. After the batch is stored, a second short transaction upserts one `error_issues` row per fingerprint and service (counts, first and last seen, first and last `service.version`, newest sample with stack trace and trace id) and adds hourly counts (`error_issue_counts`). A resolved issue that happens again (after it was resolved) is reopened and counted as a regression; an ignored issue stays ignored. People resolve, ignore, reopen and assign issues (`incident.manage`, audited `error_issue.updated`). Retention: hourly counts as metrics; issues once not seen for the intelligence period.

**Why:** developers look at errors every day, not only during incidents; grouping turns thousands of lines into a short list of distinct problems with an owner and a status, and shows which release introduced or fixed them. Fingerprinting at ingestion is cheap (one hash per error line, bounded input) and lets the issue page list raw occurrences through an index. Counting in a separate transaction keeps the rule that a secondary feature can never cost a batch its telemetry.

**Rejected:** grouping by message text alone (every id and number would make a new issue); grouping at query time (slow, and no stable identity for status and assignment).

**Limits:** heuristic grouping can split one problem (different code paths) or merge two (same frames); no per-user counts (no user identity is collected); no source-code links.

## ADR-037 — Detection compares with the same time yesterday and a week ago (2026-12-02)

**Decision:** For every series the backend also reads the same metric around the same time of day yesterday and seven days ago (the evaluation window ± 15 minutes) and sends each day as its own list (`seasonal`). A finding against the last three hours is suppressed when, for **at least two** earlier days with enough data (15 usable minutes each), the observed value passes none of the usual tests against that day (score, minimum change, minimum ratio; for drops, falling to half). Suppressed series are counted (`seasonal_normal`, shown on the Anomalies screen); findings that survive say "also unusual for this time of day (usually X)" and store the value as evidence.

**Why:** the most common false alarm was a normal daily pattern: the morning ramp-up looked like a traffic spike against a quiet night. Requiring two days to agree means a repeat of yesterday's outage is still reported; only a real pattern suppresses. It needs no new storage (the aggregates are kept 30 days) and little extra work (two short windows per service).

**Limits:** services younger than seven days, or with raw data kept for less than seven days (database p95), are judged on recent history alone; patterns on other cycles (monthly batches, holidays) are not learned.


## ADR-038 — Replay: detection over a past period, kept apart from live data (2026-12-02)

**Decision:** A replay (`replay_runs`) runs anomaly detection over a stored period of 15 minutes to 72 hours, for all applications, one application or one service, at a chosen sensitivity. For every minute of the period it builds exactly the series live detection would have built at that minute (the same 180 minutes of history, the same busiest endpoints, the same comparison with yesterday and last week) and asks the ML service. Each service's data is read once for the whole period and sliced in memory, so a replay of an hour over seven services takes seconds. Findings follow the live rules in memory (`ReplayEngine`): merge into the active anomaly of the same series, end after `resolve-after` without a sighting, open an incident for a high or critical anomaly or two together, join the application's open incident, end the incident when its anomalies have ended. Each incident found gets the same root-cause analysis as a live one (`RcaService.analyzePeriod`), over the minutes its anomalies were seen. Results go to `replay_incidents` and `replay_anomalies`; nothing live is written, so nobody is notified and analytics do not change. Replays run on one background thread, one at a time per organization (a partial unique index); a heartbeat marks one lost with its server as failed. The newest 20 finished replays are kept.

**Why:** live detection only ever looks at the last few minutes, so telemetry that arrived while detection was off, imported history, or a period being investigated after the fact was never judged. Replay answers "what would detection have said?" without waiting for the problem to happen again, lets people try another sensitivity on a known incident, and gives detection changes a regression test (`demo_data.py --past-incidents` loads three known incidents at once). Keeping results apart avoids every risk of mixing past and live state: duplicate incidents, alerts about the past, distorted incident statistics.

**Rejected:** writing replay results into the live tables with past timestamps (would need a replay flag in every reader: alerts, analytics, correlation, the sidebar); calling the live job once per minute (re-reads the database each minute: minutes per hour of data instead of seconds).

**Limits:** the busiest endpoints are chosen over the whole period, not per minute; replayed incidents cannot be acknowledged or worked on; a replay needs the ML service; one instance runs replays (a replay queued on an instance that stops is marked failed).
