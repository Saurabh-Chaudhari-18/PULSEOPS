# PulseOps — Implementation Status

Statuses: `NOT STARTED` · `IN PROGRESS` · `BLOCKED` · `COMPLETED`

Last updated: 2026-12-01 (v1.1 enhancements written; PC test run pending)

## Phase Overview

| # | Phase | Status |
|---|---|---|
| 0 | Repository Inspection and Planning | COMPLETED |
| 1 | Project Foundation and Development Environment | COMPLETED |
| 2 | Database Schema and Migrations | COMPLETED |
| 3 | Authentication and Multi-Tenant Organization Management | COMPLETED |
| 4 | Projects, Services and Integration Management | COMPLETED |
| 5 | API Credentials and Integration Onboarding | COMPLETED |
| 6 | REST Telemetry Ingestion | COMPLETED |
| 7 | OpenTelemetry OTLP Ingestion | COMPLETED |
| 8 | Java Sample Application Integration | COMPLETED |
| 9 | Application and API Monitoring | COMPLETED |
| 10 | Database Monitoring | COMPLETED |
| 11 | Logs and Distributed Traces | COMPLETED |
| 12 | Python ML Service and Anomaly Detection | COMPLETED |
| 13 | Incident Correlation | COMPLETED |
| 14 | Root Cause Analysis and Recommendations | COMPLETED |
| 15 | Alerts and Notifications | COMPLETED |
| 16 | Analytics Dashboard | COMPLETED |
| 17 | Security and Performance Hardening | COMPLETED (load test not yet measured — #52) |
| 18 | SaaS and Self-Hosted Deployment | COMPLETED (self-hosted verified on the PC; SaaS prepared, not deployed) |
| 19 | Documentation and Final Product Validation | IN PROGRESS — PC validation steps 1–4 passed; Docker, load test, CI pending |
| FE | Frontend (all screens) | COMPLETED |
| v1.1 | Deployments, dependency map, single-instance jobs | CODE COMPLETE — PC test run pending |

---

## Phase 0 — Repository Inspection and Planning — COMPLETED

**Findings**
- `F:\PULSEOPS` on the development machine: empty → initialize monorepo (per Part 17.1).
- Cloud build workspace: Java 21 (OpenJDK 21.0.13), Maven, Gradle, Node 22.23/npm 10.9, Python 3.13, PostgreSQL 16.15 (local server), git, Docker CLI.
- Python available now: scikit-learn 1.9.1, pandas 3.0.5, numpy 2.5.3, scipy 1.18.1, joblib 1.6.0, pytest 9.1.1, pydantic 2.13.5, starlette 1.7, uvicorn 0.54. Missing: fastapi, httpx, sqlalchemy, psycopg2.
- **Constraint:** package registries (Maven Central, npm, PyPI) currently blocked in the build workspace → Java compilation and npm installs blocked until network capability is enabled (see KNOWN_ISSUES.md #1).

**Workflow decision:** implement and verify in the cloud workspace; sync repository to `F:\PULSEOPS` at each phase boundary. The 8 GB development machine is not required to run heavy builds.

---

## Phase 1 — Project Foundation — COMPLETED (2026-11-20)

**Files created:** README.md, .gitignore, docs/{PRD,ARCHITECTURE,DEVELOPMENT,IMPLEMENTATION_STATUS,DECISIONS,KNOWN_ISSUES}.md, backend/pom.xml, backend application.yml (base + dev + prod profiles), PulseOpsApplication.java, ml-service/requirements{,-dev}.txt + app skeleton, frontend/package.json + vite.config.ts + tsconfig.json.

**Tests executed:** none applicable (scaffold); Java/npm builds pending network capability (KNOWN_ISSUES #1).

**Acceptance:** monorepo structure per Part 14 in place; git on `main`; tracking docs live; dependency versions pinned per ADR-008 pending first online build.

**Next steps:** docs API.md/SECURITY.md/DEPLOYMENT.md/CONTRIBUTING.md are written in their owning phases (6–7, 17, 18) rather than as empty stubs.

---

## Phase 2 — Database Schema and Migrations — COMPLETED (2026-11-20)

**Files created:** `backend/src/main/resources/db/migration/V1–V8` (helpers, identity, application management, telemetry, intelligence, alerting+administration, RBAC seed, Row-Level Security), `scripts/verify_migrations.sh`, docs/DATABASE.md.

**Deliverables:** 27 tables across all six required groups; UUID PKs, FKs, CHECK constraints, partial unique indexes (soft deletes, active-incident dedup), BRIN time indexes, updated_at triggers, hashed-only secrets columns, 22 tables under FORCE RLS with fail-closed tenant policies, deterministic RBAC seed (11 permissions, 4 system roles).

**Tests executed:** `scripts/verify_migrations.sh` on PostgreSQL 16.15, applying all migrations as non-superuser `pulseops_app` — PASS. Assertions: schema inventory; seed catalog; cross-tenant write rejected by RLS; cross-tenant read returns 0 rows; queries without tenant context fail closed; org creation allowed pre-context while reads stay hidden; updated_at trigger; CHECK violations rejected (user status, error_count ≤ request_count); case-insensitive email uniqueness.

**Known issues:** retention cleanup jobs land in later phases (KNOWN_ISSUES #3); backend `SET LOCAL app.current_org_id` wiring lands in Phase 3 (KNOWN_ISSUES #4).

---

## Phase 3 — Authentication and Multi-Tenant Organization Management — COMPLETED (2026-11-21)

**Objectives:** registration with email verification, login, JWT access tokens, rotating refresh tokens with theft detection, logout/revocation, password reset, organization creation and management, team & role management, RBAC enforcement, tenant context wired into PostgreSQL RLS, audit logging.

**Completed tasks (code)**
- `common`: typed config (`PulseOpsProperties`), uniform errors (`ApiError`, `GlobalExceptionHandler`), security config (stateless JWT resource server, CORS allow-list, security headers, deny-by-default), JWT HS256 issue/validate with fail-fast secret validation, secure token generation + SHA-256 hashing, fixed-window rate limiter, pagination primitives, mail port (dev-log / SMTP, fail-fast when misconfigured, async + after-commit dispatch).
- `common.tenancy`: `TenantContext`, `TenantAwareDataSource` (sets org + user settings on every pooled checkout), `TenantContextInterceptor` (membership + `@RequiresPermission` enforcement, 404 for non-members), `OrgAccess` argument resolver.
- `auth`: register / verify-email / resend / login / refresh (rotation + reuse detection) / logout / forgot / reset; change password and sign-out-everywhere; HttpOnly SameSite=Strict refresh cookie + CSRF header guard; per-IP/per-email rate limits; enumeration-resistant responses.
- `user`: profile read/update, password policy.
- `organization`: create (creator → OWNER, RLS-safe ID-first creation), list mine, get, update, soft delete with slug confirmation; members list/add/change role/remove/leave with owner-only escalation and last-owner protection under row locks.
- `rbac`: system role catalog, per-request access resolver, `/access` and `/roles` endpoints.
- `audit`: transactional audit writer (org always from tenant context) + paginated, filterable audit log endpoint.
- Migration **V9** user-scoped RLS policies.

**Files created:** ~60 main classes across `common`, `auth`, `user`, `organization`, `rbac`, `audit`; `V9__user_scoped_rls.sql`; 15 test files (~60 test methods); docs `API.md`, `SECURITY.md`.
**Files modified:** `pom.xml` (+spring-boot-starter-mail), `application.yml`, `PulseOpsApplication.java`, `scripts/verify_migrations.sh`, DATABASE / DEVELOPMENT / DECISIONS (ADR-009…013) / KNOWN_ISSUES.

**Tests executed**
- ✅ `scripts/verify_migrations.sh` (V1–V9) on PostgreSQL 16.15 — PASS, including new user-scope assertions.
- ✅ Every SQL statement embedded in the Java services executed against PostgreSQL under the same tenant/user contexts the code sets (access resolver, org listing, member listing, role catalog, audit insert/list, platform vs tenant audit rows) — correct results; forged platform audit row from a tenant context rejected by RLS.
- ✅ javac parser over all 91 Java files — 0 syntax errors.
- ✅ Full javac attribution without dependencies — every remaining error is attributable to absent external libraries (Spring/JPA/AssertJ/Mockito); 0 errors in references between PulseOps classes (ADR-013).
- ✅ **First real JUnit run (2026-11-21, developer PC, IntelliJ 2025.3, JDK 25, Spring Boot 3.5.6) on commit 129a6b1:** all main code **compiled against the real Spring/Hibernate/Nimbus libraries**; 69 tests: 65 passed, 2 skipped by design (`TenantIsolationIntegrationTest`, no `PULSEOPS_TEST_DB_URL`), **2 failed → fixed**:
  - `JwtServiceTest`: reported `expiresAt` kept nanoseconds while the JWT `exp` claim is whole seconds → real (minor) bug; `JwtService` now truncates to seconds.
  - `MemberServiceTest`: test misuse — a mock's getter was called inside another stubbing's `thenReturn` (`UnfinishedStubbingException`); role fixtures are now real `Role` objects.
- ✅ **Second run (commit 4f062fe, same environment): 181 tests — 179 passed, 0 failed, 2 skipped** (DB-gated). Covers every unit test of Phases 3–6. (The `ERROR … db down` log line comes from `TelemetryProcessorTest` simulating a storage outage on purpose.)
- ✅ **Third run (commit 113e28a) with PostgreSQL 16.15 in Docker — first real application boot:** Flyway applied V1–V10 to an empty database; Hibernate `validate` passed for every entity; both security chains and the telemetry processor started. 179 unit tests passed. **3 DB-only failures, fixed:**
  - **Real bug — registration and organization creation:** `AuditService` writes with JDBC immediately, but the user/organization it references (FK) was still pending in the JPA persistence context → FK violation → 409. Fix: `AuditService.record` flushes pending JPA changes first (regression test `AuditServiceTest`).
  - Test bug: `TenantIsolationIntegrationTest` ran Flyway on its deliberately single-connection pool; Flyway needs two connections → 30 s timeout. It now migrates through a separate connection.
- ✅ **Fourth run (commit 72cb9fc): `FullJourneyIntegrationTest` passed** — full application on PostgreSQL: register → login → org → project → service → key → REST telemetry → CONNECTED, redaction and route templating verified in the stored rows, RLS hides data without context, cross-tenant 404, revoked key 401, JWT rejected on ingest, refresh rotation + reuse revocation, CSRF header, actuator exposure. `TenantIsolationIntegrationTest`: RLS **correctly rejected** the cross-tenant write, but the assertion read Spring's wrapper message ("bad SQL grammar") instead of PostgreSQL's root cause → assertion fixed.
- ✅ **Fifth run (commit fe71e51) — ALL GREEN, exit code 0:** every unit test plus `TenantIsolationIntegrationTest` and `FullJourneyIntegrationTest` against PostgreSQL 16.15. **Phases 3, 4, 5 and 6 acceptance criteria met → COMPLETED.**
- (historical) Remaining for COMPLETED: re-run of the DB-gated tests (`TenantIsolationIntegrationTest`, new `FullJourneyIntegrationTest` which also proves application boot + Hibernate validation) against PostgreSQL — see DEVELOPMENT.md. Previously listed as not yet run: JUnit/Mockito unit tests (rate limiter, tokens, JWT round-trip/forgery/expiry, password policy, slugs, refresh rotation & reuse detection, login/registration enumeration defences, password reset, member role invariants, tenant interceptor) and `TenantIsolationIntegrationTest` (real RLS through a single-connection pool). Application boot (Hibernate `validate`) also unverified.

**Acceptance criteria (Phase 3 is COMPLETED only when all pass)**
1. `mvn test` green, including `TenantIsolationIntegrationTest` against PostgreSQL. ⏳
2. App boots with `dev` profile; Flyway applies V1–V9; Hibernate validation passes. ⏳
3. Manual journey from DEVELOPMENT.md works: register → dev-mail link → verify → login → create org → refresh rotates cookie → reused refresh token revokes sessions. ⏳
4. Cross-tenant access returns 404 / RLS rejects cross-tenant writes. ✅ (DB level) ⏳ (HTTP level)

**Pending tasks:** run the build + tests (blocked by KNOWN_ISSUES #1); invitation emails for unregistered users (deferred); scheduled cleanup of expired tokens (Phase 17).

**Next steps:** once a build is possible, fix any compile/test failures, then mark Phase 3 COMPLETED and start Phase 4 (projects & services). Phase 4 work can proceed code-first in parallel if builds remain blocked.

---

## Phase 4 — Projects, Services and Integration Management — COMPLETED (2026-11-21)

**Completed (code):** `project` module (create/list+search/get/update/archive/restore/soft delete with name confirmation; service & connected-service counts), `appservice` module (services per project and org-wide; CRUD, archive/restore, soft delete; connection state in every view), case-insensitive enum input, escaped LIKE search (`LikePatterns`), domain events (`ProjectDeactivated`, `ServiceDeactivated`) so deletions cascade to services and credentials in the same transaction without circular dependencies.

**Tests executed:** every list/detail SQL statement run on PostgreSQL under tenant context (counts, filters, literal `%`/`_` search, case-insensitive unique names with soft-delete reuse, cross-tenant invisibility) ✅. Offline javac checks ✅. Unit tests written (`ProjectServiceTest`, `ServiceCatalogServiceTest`, `ProjectDetailsTest`, `LikePatternsTest`) ⏳ not executed.

**Acceptance (pending build):** CRUD via HTTP with RBAC; archived project blocks new services/keys/telemetry; deleting a project revokes its keys.

## Phase 5 — API Credentials and Integration Onboarding — COMPLETED (2026-11-21)

**Completed (code):** `credential` module (key format, hashed storage, create-once, list, revoke, rotate with grace, expiry, last-used throttling, revocation on project/service deletion, `CredentialAuthenticator` using the V10 hash-scoped policy); `integration` module (connection lifecycle NOT_CONNECTED → WAITING_FOR_DATA → CONNECTED only on real telemetry; CONNECTION_ERROR; DISABLED; verification status with `receivingNow`/`nextStep`; installation guides for REST (available) and Java agent/OTLP (marked unavailable until Phase 7)). Migration **V10**.

**Tests executed:** V10 policy behaviour on PostgreSQL (only the presented hash's row visible, setting cleared at commit, wrong hash sees nothing, hash context cannot write) ✅ — now permanent assertions in `verify_migrations.sh`. Connection-status upserts (first telemetry, 30 s write throttle, error → connected → error-while-connected, disabled never re-enabled) ✅. Unit tests written (`IntegrationCredentialTest`, `CredentialServiceTest`, `CredentialAuthenticatorTest`, `IntegrationConnectionTest`, `IntegrationServiceTest`) ⏳.

## Phase 6 — REST Telemetry Ingestion — COMPLETED (2026-11-21)

**Completed (code):** `POST /api/v1/ingest/v1/events` on a dedicated security chain; key from `X-PulseOps-Key` or `Bearer`; per-key rate limit; stream-enforced body limit; JSON parsing; tenant-scoped service resolution (no auto-creation, scope checks, archived/disabled refusal); `EventNormalizer` (all-or-nothing validation with indexed errors, normalization, truncation); `SensitiveDataRedactor`; `RouteTemplates`; `ApiMetricAggregator` + `LatencyHistogram` (ADR-014); bounded async `TelemetryProcessor` (ADR-016) writing through the `TelemetryStore` port (`JdbcTelemetryStore`: raw events, merged minute aggregates, error logs) and marking connections CONNECTED.

**Tests executed**
- ✅ **Compiled and executed** (JDK-only classes): `RouteTemplates`, `SensitiveDataRedactor`, `LatencyHistogram`, `EventNormalizer`, `ApiMetricAggregator` — 81 assertions, all passing.
- ✅ Storage SQL on PostgreSQL: event insert with JSONB attributes, error-log insert satisfying trace/span CHECKs, cross-tenant insert rejected by RLS, histogram-merging upsert, range aggregation with `pulseops_histogram_sum`.
- ✅ Offline javac checks over 159 files.
- ⏳ JUnit: `IngestServiceTest`, `TelemetryProcessorTest`, `BoundedBodyTest`, `IngestControllerTest` + JUnit ports of the executed checks.

**Acceptance (pending build):** sample batch → 202 → rows in `telemetry_events`/`api_metrics`/`application_logs` → service CONNECTED; revoked/expired/invalid keys 401; oversize 413; invalid events 400 with field paths; cross-service/tenant writes impossible.

## Phase 7 — OpenTelemetry OTLP Ingestion — COMPLETED (2026-11-21)

**Completed (code):** OTLP/HTTP binary-protobuf receiver at `/otlp/v1/traces|logs|metrics` (ADR-019) using `io.opentelemetry.proto:opentelemetry-proto:1.5.0-alpha`.
- `otlp.decode`: `OtlpPayload` (identity/gzip, 16 MiB decompression cap), `OtlpDecoder` (ID/timestamp validation, AnyValue conversion, kind/status mapping, per-resource grouping).
- `otlp.mapping` (protobuf-free): `OtlpAttributes` (limits, redaction, SQL sanitizing, command-line dropping), `SqlSanitizer`, `SpanAnalyzer` (SERVER span → API request; DB client span → `database_operations`; `exception` events → ERROR logs; old and new semantic conventions), `LogLevels`, `MetricPointAggregator` (one-minute series, 2000-series cap).
- `otlp.service.OtlpIngestService`: key auth + shared per-key rate limit, resource → service attribution (service-scoped vs project-wide keys, never auto-create), one batch per service, queue-capacity check, `partial_success` reporting, Java-agent source detection.
- `otlp.api`: `OtlpController` (protobuf-only, `google.rpc.Status` errors, `Retry-After`), `OtlpStatus`.
- Shared with REST: `IngestTargetResolver` and `IngestRateLimiter` extracted from `IngestService`; `IngestBatch` extended with spans/logs/DB operations/metric points; `TelemetryStore` gained `saveSpans`, `saveLogs`, `saveDbOperations`, `mergeMetricPoints`.
- Migration **V11**: per-tenant span uniqueness (ADR-018), `metric_points` table with RLS and retention entry.
- Java-agent and OTLP installation guides enabled (gzip + `http/protobuf`).

**Tests executed (cloud)**
- ✅ `verify_migrations.sh` on PostgreSQL 16 with new V11 assertions: same trace/span ID accepted for two tenants, retry ignored within a tenant, metric merge (`3/350/50/200/200`), `metric_points` isolated by RLS.
- ✅ All four new store statements `PREPARE`d and executed on PostgreSQL (types and CHECK constraints satisfied).
- ✅ Compiled and executed (JDK-only, real JUnit test sources with a minimal runner): `OtlpMappingTest` (52 assertions), `OtlpPayloadTest` (6, incl. 48 KB → 50 MB gzip bomb stopped), `OtlpStatusTest` (12, wire bytes checked by hand).
- ✅ Offline javac checks over 183 files: no errors except absent external libraries.

**Tests executed on the developer PC (2026-11-21, JDK 25, IntelliJ "All in pulseops-backend", **223/223 tests passed**, 9.3 s):** compiles against `opentelemetry-proto` 1.5.0-alpha / `protobuf-java` 4.28.3; Flyway applied V11 to the existing V10 database; `OtlpDecoderTest`, `OtlpIngestServiceTest`, the updated `TelemetryProcessorTest`, and the end-to-end `FullJourneyIntegrationTest.openTelemetryJavaAgentExportsBecomeTracesLogsDbCallsAndMetrics` (gzip trace export with partial rejection, logs, metrics, protobuf error bodies, CONNECTED, span dedupe, redaction, stored rows checked under RLS) all pass alongside every earlier test. The `db down` stack trace in the log is the expected output of `storageFailureIsCountedAndDoesNotMarkConnected`.

## Phase 8 — Java Sample Application Integration — COMPLETED (2026-11-23)

**Completed (code):** `examples/order-service` — Spring Boot 3.5.6 order service with no observability code: order reads/lists/creation (JPA on H2), an inventory API called over real HTTP (CLIENT→SERVER trace hop), a simulated payment provider (402 + WARN log above a limit), unknown SKUs (422), validation errors (400), a sales report query, a built-in asynchronous traffic generator (~2 req/s), and runtime fault injection (`/admin/chaos`: `latency`, `errors`, `slow-db` via an H2 sleeping function so the delay is on the JDBC span, `outage`). Loopback-only by default because the chaos endpoint is unauthenticated.
- `run-with-agent.ps1` / `.sh`: download a pinned OpenTelemetry Java agent (2.32.0) on first use and start the app with the standard `OTEL_*` settings from the PulseOps installation guide (http/protobuf, gzip, `x-pulseops-key`).
- `scripts/dev-bootstrap.ps1` / `.sh`: create or reuse the demo account, organization, project and service, select the Java-agent integration and issue a service-scoped key; `scripts/dev-status.ps1` shows the connection status.
- README with the full Windows walkthrough and SQL to inspect stored traces, API metrics, DB operations, logs and metrics before the dashboards exist.

**Tests executed (cloud):** offline javac checks over the sample's 18 files (no errors beyond absent libraries); `dev-bootstrap.sh` run against a mock of the PulseOps API (first run creates, second run reuses, wrong password fails cleanly with exit 1).

**Acceptance run on the developer PC (2026-11-23, JDK 25, Windows):** backend on a fresh `pulseops_dev` database (Flyway V1–V11); `dev-bootstrap.ps1` created account → organization → project → service → JAVA_AGENT integration → service-scoped key; sample built with Maven `package` (its tests run in that step); started with OpenTelemetry Java agent 2.32.0 via `run-with-agent.ps1`. Result: integration status **CONNECTED**, `receivingNow=true`, and `api_metrics` populated from agent spans for all four routes (`/api/orders/{id}` 147, `/api/orders` 144, `/internal/inventory/{sku}` 88, `/api/orders/report` 25 requests in the first minutes; 0 server errors with faults off — 404/402/422 are client errors by design). The agent's parametrized `http.route` was used, so no high-cardinality paths.

**Notes from the run:** ports 8080 (Apache httpd) and 8090 (another desktop app) were taken on the PC, so the backend ran on `PULSEOPS_PORT=18080`; `dev-bootstrap.ps1` now prints `-BaseUrl/-OtlpEndpoint` hints for non-default ports. While the backend was down the agent logged connection-refused export failures and dropped that data (expected exporter behaviour).

## Phase 9 — Application and API Monitoring — COMPLETED (2026-11-23)

**Completed (code):** `monitoring` module (ADR-020).
- `TimeWindow`: from/to/step parsing, alignment, limits (31 days, ≤ 1440 points, automatic step for ≤ 360).
- `ApiMonitoringService` over `api_metrics`: service summary (requests, req/s, 5xx/4xx, error rate, avg/p50/p95/p99/max from merged histograms, status classes, connection, health), time series for a service or one endpoint (gap-filled; empty buckets have null latency), endpoint list with 7 sort orders, search and limit, and the organization overview ("what needs attention": totals from the org-wide merged histogram, services by health, worst first).
- `RuntimeMetricsService` over `metric_points`: JVM CPU, heap used/limit (summed over heap pools), threads, loaded classes — null when not reported.
- `HealthRules`: NO_DATA / HEALTHY / WARNING / CRITICAL with explanations; `MonitoringSql` keeps all queries in one place.
- `MonitoringController`: 5 read endpoints behind `telemetry.read` (API.md).

**Tests executed (cloud):**
- ✅ All 8 monitoring queries prepared and executed as `pulseops_app` under RLS on PostgreSQL 16 with fixture rows; results checked by hand (e.g. 140 requests / 10 server / 10 client errors; histograms merged across routes and minutes; 5-minute series buckets; heap = Eden 100 MB + Old 50 MB with non-heap excluded; CPU 0.2).
- ✅ `TimeWindowTest` (15 checks) and `HealthRulesTest` (18 checks, incl. hand-computed p50/p95/p99 from a histogram) compiled and executed.
- ✅ Offline javac checks over 194 files.

**Tests executed on the developer PC (2026-11-23):** **233/233 passed** (11.7 s), including `ApiMonitoringServiceTest`, `TimeWindowTest`, `HealthRulesTest` and the extended OTLP journey (summary, endpoints, endpoint series, runtime heap, overview, 400 on a bad range, 404 for a non-member).

**Acceptance on live data (sample service + Java agent, `scripts/dev-monitoring.ps1`):**
- `errors` fault → service CRITICAL, reason "Server error rate 20.1 %"; only `POST /api/orders` and `GET /internal/inventory/{sku}` carried errors (47.8 % each), 4xx reported separately.
- `slow-db` fault → CRITICAL, reason "p95 latency 1930 ms" with 0 % errors; `/api/orders/report` and `/api/orders/{id}` at ~1.5–2 s and first in the p95 sort, other endpoints unaffected.
- After `normal`, the last-2-minutes window was HEALTHY (p95 10 ms).
- JVM CPU, heap and thread counts reported from agent metrics.
- Observed limitation: when nearly all requests sit just above a bucket bound (e.g. 1.5 s), p50/p95/p99 can coincide at the observed maximum — expected histogram resolution (ADR-014).

## Phase 10 — Database Monitoring — COMPLETED (2026-11-23)

**Completed (code):** `DatabaseMonitoringService` + `DatabaseMonitoringController` (ADR-021): database summary with breakdown by system × operation type and health; query-shape table with share of database time, slow-call counts, exact percentiles, last seen and the slowest call's trace ID; per-statement or overall time series; individual slow/failed calls with trace and span IDs; connection-pool gauges (used/idle/max/pending/peak) under both metric naming conventions; database totals in the organization overview. `HealthRules` generalised to per-signal thresholds (HTTP and database). `scripts/dev-monitoring.ps1` now shows the database section.

**Tests executed (cloud):**
- ✅ All 8 database queries prepared and executed as `pulseops_app` under RLS on PostgreSQL 16 with fixture calls and pool metrics; results checked by hand (5 calls / 1 error / 2 slow; exact p95 1580 ms; query shapes ordered by total time with the slowest trace ID; 5-minute series; slow-call and errors-only listings; pool used 4 avg / 6 peak / idle 8 / max 10 from the older Hikari metric names).
- ✅ `HealthRulesTest` extended (24 checks incl. database thresholds) compiled and executed.
- ✅ Offline javac checks over 199 files.

**Tests executed on the developer PC (2026-11-23):** **237/237 passed** (10.9 s), including `DatabaseMonitoringServiceTest` and the extended OTLP journey (database summary, `slowMs`, operations with share and trace link, calls, series, pool unavailable, invalid sort → 400, overview database totals).

**Acceptance on live data (sample + Java agent, `slow-db` fault, last 5 minutes):** database health CRITICAL ("p95 latency 1514 ms"), 623 calls, 168 slow; `SELECT PULSE_SLEEP(?)` first with 99.9 % of database time (avg 1509 ms) while the Hibernate order queries stayed at 0–1 ms; statements shown with literals removed; HikariCP pool gauges received from the agent (used ≈ 1.25, idle ≈ 8.75, max 10, waiting 0); the HTTP view simultaneously showed the two affected endpoints (`/api/orders/{id}`, `/api/orders/report`) at ~1.5 s.

## Phase 11 — Logs and Distributed Traces — COMPLETED (2026-11-23)

**Completed (code):** `explore` module (ADR-022).
- `LogExplorerService`: search by time, service, minimum or exact levels, message text and trace ID, newest first with keyset cursors; per-level volume histogram.
- `TraceExplorerService`: trace search (recent with cursors, or slowest), filters for service, minimum duration, errors only and root operation; single trace as a depth-first span tree with offsets, orphans, attributes and the trace's logs.
- `TraceTree` (depth-first ordering, orphan roots, cycle-safe) and `Cursor` (opaque, validated).
- `ExplorerController` (4 endpoints, `telemetry.read`); `scripts/dev-explore.ps1` prints recent warnings/errors, the slowest traces and the slowest trace's tree.

**Tests executed (cloud):**
- ✅ All 5 explorer queries prepared and executed as `pulseops_app` under RLS on PostgreSQL 16 with fixture spans and logs: pagination resumes exactly after the cursor row; level/text/trace filters; histogram per level; recent vs slowest ordering; error-only, duration and name filters; trace cursor; a trace with an unreceived root reported `has_root=false`; another tenant's span with the **same trace ID** never appears in counts or trees.
- ✅ `CursorAndTreeTest` (9 checks: micro-second cursor round trip, tampered cursors, depth-first order, orphans, cycles) compiled and executed.
- ✅ Offline javac checks over 209 files.

**Tests executed on the developer PC (2026-11-23):** **244/244 passed**, including `ExplorerServicesTest` and the extended OTLP journey (trace list and filters, trace tree with offsets and logs, log search with level + text, cursor paging, histogram, 400s for bad trace ID/cursor, 404 for unknown and foreign traces).

**Acceptance on live data (`scripts/dev-explore.ps1`):**
- `errors` fault: each failed order produced four ERROR logs (inventory lookup failed → exception → servlet error → "Could not place order"), all carrying the same trace ID.
- Normal traffic, last 3 minutes: full trees, e.g. 8 spans / 268 ms — traffic CLIENT `POST` → SERVER `POST /api/orders` → CLIENT `GET` → SERVER `GET /internal/inventory/{sku}`, then `OrderRepository.save` → `Session.persist` → CLIENT `INSERT orders.orders` → `Transaction.commit`, with the trace's INFO log attached; WARN "Payment declined" logs linked to their traces.
- A first run during heavy machine load (tests + backend restart on the 8 GB PC) showed ~39 s client spans and traces missing middle spans: the sample JVM was stalled and the agent dropped exports while PulseOps restarted. The explorer displayed it faithfully (orphan roots); a re-run once the machine was idle was normal.
- Follow-up done: trace summaries gained `entryName` (first SERVER span) because the sample's self-generated traffic makes HTTP-client spans (named only `POST`/`GET`) the roots; `name` search matches either. Verified on PostgreSQL.

## Phase 12 — Python ML Service and Anomaly Detection — COMPLETED (2026-11-24)

**Completed (code):**
- `ml-service` (FastAPI, numpy, pydantic; ADR-023): robust median/MAD detection with per-metric practical-significance guards, severities and explanations; `POST /v1/detect` (shared secret, constant-time compare, 4 MiB body limit, ≤ 200 series × 1440 points, strict validation, docs endpoints disabled); refuses to start without a ≥ 32-character secret unless explicitly in insecure dev mode; Dockerfile (non-root); README with rules.
- Backend `anomaly` module (ADR-024): `AnomalyDetectionJob` (minute schedule; cross-tenant discovery via the V12 SELECT-only `app.discovery` policy; per-tenant series building for service + top-10 endpoints, database p95 and pool utilisation; upsert/merge; auto-resolve after 10 min), `MlClient`, `SeriesBuilder`, `AnomalyService` + `AnomalyController` (list with filters and cursors, detail, dismiss with audit, detection status).
- Migration **V12**: discovery policy; anomalies gain scope, reason, occurrences, last_seen_at, resolved_at, status `resolved`; one active anomaly per service × metric × scope.
- `scripts/dev-anomalies.ps1`.

**Tests executed (cloud):**
- ✅ Python: 19 tests — detection (latency/DB spikes with severity and reason, noise and small absolute changes ignored, single bad minute ignored, sparse minutes ignored, insufficient history reported, error rate from a zero baseline and its minimum failed-request count, traffic drop with missing minutes, low-traffic drops ignored, traffic spike, sensitivity levels, flat-baseline spread floor, non-finite values), request validation/limits, and the backend JSON contract. The FastAPI HTTP tests are skipped here (FastAPI not installable in the cloud sandbox).
- ✅ `verify_migrations.sh` with V12 assertions: discovery sees both tenants only with the setting, cannot write, and the setting does not survive the transaction; anomaly upsert keeps the worse severity/higher score and counts occurrences; a resolved anomaly does not block a new one.
- ✅ All 11 anomaly queries prepared and executed on PostgreSQL 16 (discovery, per-minute service/endpoint/database/pool series, upsert insert vs merge, severity filter, stale resolution, dismiss).
- ✅ Offline javac checks over 216 files.

**PC run 1 (2026-11-24):** backend **249/249 passed** (incl. `AnomalyUnitTest` and the journey's detection step against the stub ML service). Python on Windows (3.12, FastAPI 0.165): 24/25 — the oversize-body test used a body below its own 10 KB test limit. Review of that test exposed a real gap: the limit only checked `Content-Length`, so a chunked request had no limit. Fixed with a pure-ASGI `BodyLimitMiddleware` that counts streamed bytes and replays the buffered body (3 ASGI-level tests run here; a chunked-request API test added).

**Live acceptance (2026-11-24, sample + Java agent + real ML service on Windows):** after the detection status gained skip reporting, the `slow-db` fault produced exactly four CRITICAL anomalies — `db_duration` (1514 ms vs usual ~1 ms), `response_latency` for `GET /api/orders/{id}` (1563 ms vs 16 ms) and `GET /api/orders/report` (1542 ms vs 39 ms), and the service-level p95 (1563 ms vs 32 ms) — while unaffected endpoints, error rates and traffic stayed quiet; the new `PUT /admin/chaos` series were reported as "insufficient history" instead of judged; a repeat run merged into the same anomalies (`occurrences` 2). Reason formatting now keeps a decimal below 10 ms ("usual 0.7 ms").

**Final PC results (2026-11-24):** backend **250/250 passed**; ML service **30/30 passed** on Windows (Python 3.12, FastAPI 0.165; one Starlette deprecation warning, KNOWN_ISSUES #34). After the fault was switched off detection reported 0 findings and the four anomalies moved to `resolved` 10 minutes after they were last seen (occurrences 6–7 while the fault lasted).

**Next:** Phase 13 (incident correlation).

## Phase 13 — Incident Correlation and Incident Management — COMPLETED (2026-11-24)

**Completed (code):**
- `IncidentCorrelator` (ADR-025), run after every detection pass per organization: new anomalies join their project's active automatic incident or open one (≥ 2 anomalies, or one high/critical); severity raised to the worst anomaly; title/summary regenerated while nobody has acted; `anomalies_recovered` event and automatic resolution of untouched incidents once all linked anomalies have ended. Detection status reports `incidentsCreated`.
- `IncidentRules` (problem family, title, summary, threshold) and `IncidentTransitions` (lifecycle) as pure classes.
- `IncidentService` + `IncidentController`: list (status/severity/project/service filters, window overlap, cursors), detail with linked anomalies, timeline, comments and evidence gathered live (WARN+ logs, slowest and failing traces, slowest statements for the incident's period and services), manual creation, PATCH (status transitions, severity, assignment to active members, title/summary/notes) with a timeline event per change and audit, comments (author-only delete).
- Anomaly endpoints now require `incident.read` / `incident.manage` (they are incident-intelligence data).
- Migration **V13**: new incident event types; correlation and list indexes. Events use `clock_timestamp()` so the timeline keeps the order of steps within one transaction.
- `scripts/dev-incidents.ps1` (list, detail with timeline and evidence, acknowledge/resolve).

**Tests executed (cloud):**
- ✅ `IncidentRulesTest` (5 tests, 27 checks: severities, threshold, titles for each family, summary ordering, all allowed and refused transitions) run with a JDK-only harness.
- ✅ All 25 incident queries prepared and executed on PostgreSQL 16 as the app role under RLS: correlation (unlinked anomalies, dedup conflict returns no row, idempotent linking, refresh only while untouched, recovery detection only after the last link, automatic resolution), list filters/cursor, detail parts, manual creation, every lifecycle update (acknowledged/resolved/reopen/closed timestamps), comments (other user's delete refused).
- ✅ `verify_migrations.sh` with V13 assertions (dedup, event types, isolation) — V1–V13 PASS.
- ✅ Offline javac checks over 225 files.
- ⏳ To run on the PC: `IncidentRulesTest`, `IncidentServiceParamsTest`, and journey step 10 (automatic incident from the stub's high finding, no duplicate on repeat, detail/timeline, self-resolution after the anomaly is dismissed, manual incident lifecycle, assignment, comments, 409/400/404 cases, cross-tenant 404).

**Live acceptance (2026-11-24, sample + Java agent + real ML service on Windows):** the `slow-db` fault opened exactly **one** automatic incident, critical, titled "Latency increase on order-service (database slower)". It linked the four critical anomalies (service p95, `GET /api/orders/{id}`, `GET /api/orders/report`, database p95 1514 ms vs usual 1.2 ms) plus a later low pool-utilisation finding, which joined the same incident 4 minutes afterwards. The summary listed them worst first; the timeline showed creation and each link by PulseOps. The evidence window (14:13–14:31) put `SELECT PULSE_SLEEP(?)` first among slow statements (p95 1515 ms, 627 calls), with the slow report traces. Findings: (1) the pool finding at 20 % was noise → pool findings now need ≥ 50 % (ML test added; KNOWN_ISSUES #39); (2) evidence logs were the sample's routine "Payment declined" warnings, unrelated to the fault — ranking evidence by relevance belongs to root-cause analysis (Phase 14). 

**Final PC results (2026-11-24):** backend **257/257 passed** (incl. `IncidentRulesTest`, `IncidentServiceParamsTest` and journey step 10, which exercises automatic resolution end to end against PostgreSQL); ML service **31/31 passed** with the pool-utilisation floor. Automatic resolution after the live fault was switched off was not separately observed on the PC; it is covered by the journey test and will be seen again in the frontend work.

**Next:** frontend for Phases 1–13 (in parts), then Phase 14 (root-cause analysis).

## Frontend part 1 — App shell, accounts, organizations, projects, services, onboarding — COMPLETED (2026-11-24)

**Completed (code), ADR-026:**
- Foundation: Vite config (proxy via `PULSEOPS_BACKEND_URL`), design tokens/theme, bundled IBM Plex fonts, API client (in-memory token, shared refresh, retry once, typed errors with field messages), auth context (session restore on load, offline state), route guards, app layout (sidebar by permission, organization switcher, account menu, responsive drawer).
- Screens: sign in (incl. unverified-email resend), create account (local password rules mirror the backend; verification-pending state), forgot/reset password, verify email; first-organization setup; projects list (search, active/archived, connection summary) and create; project page (services with connection status, integration keys with create-once/revoke, archive/restore/delete with typed confirmation); service page with a four-step connection guide (method, key, instructions from the backend, live verification polling every 5 s) plus ingestion on/off and archive; team (roles with descriptions, add, change role, remove, leave — owner-only rules respected in the UI); account settings (name, password change, sign out everywhere).

**Tests executed (cloud):**
- ✅ TypeScript strict check of all sources against generated stubs of the libraries (React hooks and TanStack Query typed precisely, so result narrowing and data flow are checked; MUI/router props are not).
- ✅ 10 unit tests (Vitest specs, run in Node with a shim): token sent; refresh-and-retry once; one shared refresh for concurrent 401s; failed refresh signs out and surfaces the original error; field errors; unreachable server reported as NETWORK without signing out; 204 handling and query building; time formatting; connection states; password rules.
- ⏳ On the PC: `npm install`, `npm run typecheck`, `npm test`, `npm run dev`, and a walk through the screens against the running backend.

**PC results (2026-11-24, Node 26.13, Windows):** `npm run typecheck` clean (after one fix: the Web Locks typing differs under TypeScript 5.9); `npm test` 10/10 on Vitest 4.1.12; `npm audit` 0 vulnerabilities (Vitest 3 advisories fixed by the upgrade, KNOWN_ISSUES #42); `npm run dev` on Vite 7.3.8 against the backend on 18080. Signed in with the demo account; the projects list, the Shop project (service, integration key) and the order-service connection page rendered with live data. Review found one inconsistency (green "Connected" in the list vs "no recent data" on the service page) — fixed (#43). Not yet walked through on the PC: registration, team and account screens.

**Next:** frontend part 2 (overview, API and database monitoring, logs, traces, anomalies, incidents).

## Frontend part 2a — Overview, service performance, database — CODE COMPLETE, awaiting PC run (2026-11-24)

**Completed (code):**
- Shared: time-range presets kept in the URL (`?range=15m|1h|6h|24h|7d`; live refresh every minute for ranges up to 6 h, every 5 minutes beyond; previous data stays on screen, dimmed, while refetching), stat tiles, health signal, a line-chart component (one y-axis, 2px lines, gaps for absent data — never drawn as zero, crosshair tooltip listing every series, legend for 2+ series, a table view of every chart). Series colours validated with the dataviz palette checker on the white chart surface (adjacent CVD ΔE ≥ 9.2; the third colour is below 3:1 contrast, covered by the legend and table view).
- Overview (new landing page): range and project filters, service counts by health, requests, server error rate, p95, database p95/slow/failed calls, "needs attention" with the backend's health reasons, all services with health, throughput, errors, p95 and last data.
- Service page with tabs: **Performance** (health banner with reasons, or a "no requests" hint linking to the connection guide; throughput, 5xx rate and p50/p95/p99 stats; latency, throughput and error-rate charts; endpoints table with route filter and sort, selecting an endpoint focuses the charts; JVM runtime charts — CPU, heap used vs limit, threads — when exported), **Database** (health, calls/s, p95, slow and failed calls; duration and call-rate charts; connection-pool chart when reported; statements with share of database time, sort and filter, selecting one focuses the charts; slow or failed individual calls), **Connection** (the part 1 guide).
- Navigation: "Observe › Overview"; `/o/{org}` opens the overview; services without data open on their connection tab.

**Tests executed (cloud):** strict TypeScript check against library stubs (TanStack Query typed precisely); 15 unit tests (client, formats, number formatting: absent data is a dash, latency/percent/rate/count/byte scales); Prettier formatting (`npm run format` added).

## Phase 14 — Root Cause Analysis and Recommendations — CODE COMPLETE, awaiting PC test run (2026-11-29)

**Completed (code), ADR-027:** `rca` module — `RcaSignals`, `SignalCollector` (reuses the API, database, runtime and trace read models; log-shape and outbound-call queries), `RootCauseRules` (nine rules, bounded confidence, fallback), `LogFingerprints`, `TfIdf`, `RcaService` (period/baseline, services from anomalies or the incident or its project, storage as recommendations, `recommendation_added` events only when the leading hypothesis changes), `RcaController` (`GET`/`POST /incidents/{id}/analysis`); the detection job analyses new or grown incidents after correlation.

**Tests executed (cloud):** `RootCauseRulesTest` (10 tests incl. the live slow-database scenario ranking "Slow database queries" first with `SELECT PULSE_SLEEP(?)`), `TfIdfTest` (3), `LogFingerprintsTest` (2) — all passing on the JDK-only harness; all 13 RCA queries executed on PostgreSQL 16 under RLS with fixtures (log lines split by period, outbound calls excluding database spans, staleness, history document); offline compile check. **To run on the PC:** the three test classes and the journey's analysis step.

## Phase 15 — Alerts and Notifications — CODE COMPLETE, awaiting PC test run (2026-11-29)

**Completed (code), ADR-028:** V14 migration; `alert` module — `AlertMetrics` (nine metrics with units, validation, comparison, plain-language messages), `WebhookTargets` (URL/email validation, internal-address guard, masking), `Notifiers` (email, webhook, Slack), `AlertService` (rules and channels with validation and audit, test sends, history with deliveries, delivery with retries), `AlertEvaluator` (scheduled; service and incident rules; firing episodes; resolve notifications), `AlertController`. Settings `PULSEOPS_ALERTS_*`.

**Tests executed (cloud):** `AlertMetricsTest` (4 tests), `WebhookTargetsTest` (4 tests: schemes, credentials in URLs, 10 internal address forms incl. 169.254.169.254 and fc00::/7, masking) — passing on the JDK-only harness; all 32 alert queries executed on PostgreSQL 16 under RLS (duplicate firing rejected with NULL service/incident, discovery, delivery bookkeeping, history and deliveries); `verify_migrations.sh` with V14 assertions — V1–V14 PASS. **To run on the PC:** the two test classes and journey step 11 (masked channel, http refused, duplicate name 409, test delivery failure recorded, rule validation, firing once with a failed delivery attempt, resolve on threshold change, cross-tenant 404).

## Phase 16 — Analytics Dashboard (API) — CODE COMPLETE, awaiting PC test run (2026-11-29)

**Completed (code):** organization-wide traffic series and endpoint ranking (in `ApiMonitoringService`, merged latency histograms, active services only); `AnalyticsService`/`AnalyticsController` — incident statistics (counts, severity, MTTA/MTTR average and median, opened/resolved series, involved services, anomalies by metric, leading root causes, alert rules fired) and per-service reliability (availability, errors, p95, incidents, anomalies). The screen is part of the frontend work below.

**Tests executed (cloud):** all 8 analytics queries and the 2 new monitoring queries executed on PostgreSQL 16 under RLS with fixtures (MTTA 300 s and MTTR 1800 s computed as expected). **To run on the PC:** journey step 12 (series, ranking with sort validation, incident statistics incl. resolved count, reliability incl. the journey's service, cross-tenant 404).

## Phase 17 — Security and Performance Hardening — CODE COMPLETE, awaiting PC test run (2026-11-29)

**Completed (code), ADR-029:** V15; `retention` module (data types and defaults, per-organization overrides with audit, usage view, hourly batched cleanup per tenant, status) and `RetentionController`; `ApiLimitsFilter` (1 MiB body limit including chunked bodies, 600 requests/min per user, after JWT authentication); Referrer-Policy and Permissions-Policy headers; JMeter plan for ingestion, dashboard/incident APIs and authentication (`performance/jmeter`) with run and recording instructions; `docs/PERFORMANCE.md` (no results recorded — none invented).

**Tests executed (cloud):** `RetentionPolicyTest` (3 tests) on the JDK-only harness; every retention delete and usage query executed on PostgreSQL 16 under RLS (batched delete stops when done; organization discovery only with `app.discovery`); migrations V1–V15 PASS. **To run on the PC:** `ApiLimitsFilterTest` (413, ingestion excluded, per-user 429 with separate users, streamed overflow) and journey step 13 (retention list with usage, custom value, validation, reset, cleanup run keeping recent data, cross-tenant 404). **Not run:** the JMeter plan (needs JMeter on the PC).

**Security test coverage (spec Part 15):** cross-tenant isolation (RLS backstop + 404 for non-members on every module, journey and isolation tests), unauthorized access (401/403/404 tests), invalid/expired/revoked keys (ingestion tests), injection (parameterised SQL only; constants for table names; LIKE escaping), payload limits (ingestion and web API), rate limits (auth, ingestion, web API), sensitive data (redaction at ingestion, masked webhook URLs, keys hashed and shown once, no secrets in logs).

## Frontend part 2b — Every remaining screen — CODE COMPLETE, awaiting PC run (2026-11-29)

**Completed (code):** navigation in four groups (Observe: overview, services, API monitoring, database monitoring, logs, traces; Respond: anomalies, incidents, root cause analysis, alerts; Insights: analytics; Set up: applications, integrations, team, settings), each item shown only with the permission its API needs.
- **Logs:** level histogram with table view, service/level/text/trace filters kept in the URL, cursor paging ("Load more"), expandable lines with attributes and a link to the trace.
- **Traces:** search by service, minimum duration, errors only; trace detail with a span waterfall (service, operation, offset and duration bars, errors marked with words) and the trace's log lines.
- **Anomalies:** filters by service, severity, state; detection status (last run, ML service reachable or not); dismiss with permission.
- **Incidents:** list with status/severity filters and paging, create dialog; detail page with status moves (acknowledge, investigate, resolve with resolution notes), linked anomalies, evidence tabs, root-cause panel, comments, timeline and details.
- **Root cause analysis:** open incidents with their leading hypothesis and confidence, re-run analysis.
- **Alerts:** history, rules (create/edit/enable, threshold with units, channels) and channels (email, webhook, Slack; test send; masked targets), evaluator status.
- **Analytics:** organization traffic series, endpoint ranking, MTTA/MTTR, incidents by severity, reliability per service.
- **Services, API monitoring, database monitoring:** organization-wide pages reusing the service tabs with a service picker.
- **Integrations:** every service's integration type and connection state with a link to its guide.
- **Settings:** organization name/description, data retention per type with usage and reset to default, audit log with action filter and paging.
- **Applications:** key rotation with a 24-hour grace period; database tab trace IDs link to the trace (KNOWN_ISSUES #45 closed).

**Tests executed (cloud):** strict TypeScript check against library stubs (TanStack Query, including infinite queries and mutations, typed precisely; MUI and router stubbed loosely, so the PC typecheck is the real check); 16 unit tests passing; every frontend API call (all endpoints in `api/endpoints.ts`) cross-checked against the backend controllers' routes — none missing; Prettier. **Not yet done:** PC `npm run typecheck`, `npm test`, and a click-through of every screen.

## Phase 18 — SaaS and Self-Hosted Deployment — CODE COMPLETE, images not yet built (2026-11-29)

**Completed (code), ADR-030:**
- `backend/Dockerfile` (Maven build stage; Temurin 21 JRE Alpine; non-root; heap from container limit; health check), `frontend/Dockerfile` (Node 22 build with `npm ci`; unprivileged nginx), `frontend/nginx/default.conf.template` (UI, `/api` and `/otlp` proxy, trusted-proxy client address, caching), `frontend/nginx/security-headers.conf` (CSP and headers for the UI), `.dockerignore` files.
- `deployment/docker-compose.yml` (postgres with volume and TCP health check, ml, backend, web; required secrets; memory limits ≈ 1.8 GB; only web published, on 127.0.0.1 by default), `deployment/postgres/init/01-pulseops.sh` (non-superuser, non-BYPASSRLS app role and database), `deployment/.env.example`, `deployment/smtp.env.example`.
- `.gitattributes` (LF for shell scripts, nginx files and Dockerfiles, so Windows checkouts still build), `.gitignore` (`deployment/smtp.env`).
- `.github/workflows/ci.yml` (migrations + RLS checks, backend tests with a PostgreSQL service, ML tests, frontend typecheck/tests/build, `npm audit`, Compose validation, image builds) and `.github/dependabot.yml`.
- `docs/DEPLOYMENT.md` (SaaS vs self-hosted, install on Linux and Windows, environment variables, HTTPS with a proxy, connecting applications, health checks, backup and restore incl. PowerShell-safe commands, upgrade, security checklist).
- Also: `ExpiredTokenCleanup` purges refresh and one-time tokens a day after expiry (KNOWN_ISSUES #3), with `ExpiredTokenCleanupTest`.
- The PC's `package-lock.json` (with Prettier) committed so `npm ci` works in images and CI.

**Tests executed (cloud):** `docker compose config` with a test `.env` (valid; missing secrets fail with clear messages); the PostgreSQL init script run against PostgreSQL 16 with a password containing a quote (role created without superuser/BYPASSRLS; database owned by it); YAML of the workflow, Dependabot and Compose files parsed; offline Java check (256 files, no errors). **Not run:** image builds and the stack itself (no Docker daemon or network in the build workspace) — KNOWN_ISSUES #54; the CI workflow (runs on first push) — #56.

## Phase 19 — Documentation and Final Product Validation — documentation COMPLETE, validation pending (2026-11-29)

**Completed:** `README.md` (what PulseOps does, honest status, quick start, stack, layout), `CONTRIBUTING.md` (workflow, tenant-isolation and schema rules, checks, style), `docs/ARCHITECTURE.md` rewritten to match the code (modules, data flow, no server push, ML service as built, deployment, CI), `docs/SECURITY.md` (web API limits, headers, outbound-request SSRF guard, retention, security test coverage map, known gaps), `docs/PRD.md` §10 (Definition of Done scorecard), `docs/DEVELOPMENT.md` (all new variables), `docs/KNOWN_ISSUES.md` (#3 resolved, #53–56 added, statuses refreshed), ADR-030.

**Final validation checklist (to run on the PC):**

| Step | Command / action | Expected |
|---|---|---|
| 1 | `git pull`, then `cd backend` and run all tests in IntelliJ with `PULSEOPS_TEST_DB_*` set | All pass, incl. RCA, alerts, analytics, retention, `ApiLimitsFilterTest`, `ExpiredTokenCleanupTest`, journey steps 10–13 |
| 2 | `cd ml-service`, `python -m pytest` | 31 passed |
| 3 | `cd frontend`, `npm install`, `npm run typecheck`, `npm test` | No type errors; all tests pass |
| 4 | Backend + ML service + `npm run dev`, then click through every screen with the sample order service running and the `slow-db` fault on | Data on every Observe screen; anomaly → incident → root cause "Slow database queries"; alert rule fires and resolves |
| 5 | Optional: `cd deployment`, create `.env`, `docker compose up -d --build` | All four services healthy; UI on http://localhost:8088 |
| 6 | Optional: JMeter plan (`performance/jmeter/README.md`) | Results recorded in `docs/PERFORMANCE.md` with machine and commit |
| 7 | Push to GitHub | CI workflow green |

Phases 14–19 and frontend parts 2a/2b move to COMPLETED only when steps 1–4 pass; Definition of Done items 20 and 22 need steps 5 and 6.

## Final validation — PC results (2026-11-30)

| Step | Result |
|---|---|
| 1. Backend tests (IntelliJ, real PostgreSQL 16 via `PULSEOPS_TEST_DB_*`) | **288 / 288 passed**, none skipped (incl. tenant isolation and full journey steps 1–13) |
| 2. ML service tests | **31 passed** |
| 3. Frontend `npm run typecheck` / `npm test` | **No type errors; 16 / 16 passed**; `npm audit`: 0 vulnerabilities |
| 4. Live click-through with the sample order service and the `slow-db` fault | **Passed** (reported by the developer): every screen shows data; anomaly → incident → root cause → alert worked. Along the way, a mistyped ML secret was clearly reported on the Anomalies screen ("401 … invalid or missing X-PulseOps-ML-Secret") |
| 5. Docker Compose stack | **Passed** (2026-11-30, Windows + Docker Desktop, Compose v5.6.1): images built from source; postgres, ml, backend and web all healthy; demo account created through nginx (`dev-bootstrap.ps1 -BaseUrl http://localhost:8088`); the sample order service sent OTLP through `http://localhost:8088/otlp`; Overview showed it connected and healthy |
| 6. JMeter load test | **Deferred** (2026-12-01, by choice): plan and instructions ready (`performance/jmeter/README.md`), JMeter not yet run; no numbers recorded (#52) |
| 7. CI on GitHub | Not yet checked (#56) |

## v1.1 — Deployments, dependency map, single-instance jobs — CODE COMPLETE, awaiting PC run (2026-12-01)

**Completed (code):**
- **Deployment tracking (ADR-031):** V16 `deployments`; versions detected from OpenTelemetry `service.version` during processing (new version or rollback after an hour; rolling updates ignored; announced deployments confirmed, not duplicated); pipeline announcements `POST /api/v1/ingest/v1/deployments` with the integration key; list / record / delete in the web API (audited). Root-cause rule `recent_deployment`; hypotheses expose version, previous version and commit. Service page: dashed deployment markers on the latency, throughput and error charts (listed in words under each chart) and a Deployments panel with a ready-to-copy pipeline step. Sample app reports `service.version` (`run-with-agent.ps1 -Version 1.1.0` simulates a deployment).
- **Dependency map (ADR-033):** `GET /dependencies` from spans — service-to-service, database, queue and external edges with calls, rate, failures, p95 and average, filtered by project or service, ≤ 7 days. New "Dependency map" screen (Observe): columns by call depth, line width by call rate, failing connections red and dashed with the word "failing" in the details, health of each service as dot and word, keyboard-reachable service nodes, and a table view.
- **Single-instance background jobs (ADR-032):** V17 `job_leases`; detection, alert evaluation, retention and token cleanup run on one backend instance at a time (KNOWN_ISSUES #32 resolved in code).

**Tests executed (cloud and the PC's Linux workspace):**
- PostgreSQL 16: migrations V1–V17 and `verify_migrations.sh` with new V16/V17 checks pass (deployments tenant-isolated, invalid commit rejected, job lease cannot be taken while held and can be taken once expired). Every new SQL statement executed as `pulseops_app` under RLS with fixtures: deployment detection/touch/insert/list/previous version/delete, RCA deployment query, job lease acquire/finish, and the four dependency map queries (service match, database name, URL host without credentials, queue; another tenant sees nothing).
- JDK unit tests: `DeploymentDecisionTest` (8), `ServiceReleaseTest` (4), `RootCauseRulesTest` (15, incl. 5 new), `TopologyAssemblyTest` (4) — all pass. `JobLeasesTest`, `ExpiredTokenCleanupTest`, `TelemetryProcessorTest` (2 new), `OtlpIngestServiceTest` (version on batches) and journey steps 14–15 need Mockito/Spring: run on the PC.
- Offline Java check: 269 files, no errors.
- Frontend: **real** `tsc -b` against the PC's installed React/MUI/Recharts/TanStack types (in the PC's Linux workspace, on a scratch clone): no errors. 21 logic tests pass (5 new for the map layout).

**Not yet done:** the backend suite in IntelliJ (expect about 300 tests), `npm test` on the PC, and a live check: restart the sample app with `-Version 1.1.0`, watch the deployment appear and the dependency map fill.

## Security audit — CODE COMPLETE, awaiting PC test run (2026-12-01)

Full audit of the system (every endpoint, row-level security on every table, authentication, roles, ingestion, outbound notifications, logs, web app, ML service, Docker, repository, dependencies). Report: [SECURITY_AUDIT.md](SECURITY_AUDIT.md). 14 problems fixed (2 high, 6 medium, 6 low); no path found for one organization to read another's telemetry, incidents, settings or members.

**Fixed:** job status endpoints scoped to the caller's organization (they exposed platform-wide counts and other tenants' error messages); per-organization error boundaries in detection, alerts and retention; linear-time SQL sanitiser, log fingerprints and URL-credential redaction (crafted text crashed or slowed processing); wider secret redaction (prefixed names, JSON, span and event names); one-time tokens moved to the URL fragment; Spring Boot 3.5.6 → 3.5.16 with mail host-name checks and timeouts; limits on password change, member addition and test notifications; mail header injection and email addresses in logs; nginx `stable` and HSTS; `dev-bootstrap` refuses remote servers.

**Tests executed (cloud):** offline Java check (no errors); JDK unit tests `SensitiveActionLimitsTest` (3), `SensitiveDataRedactorTest` (15 cases), `LogFingerprintsTest` (3), `MailHygieneTest`, the new `OtlpMappingTest` case — all pass; crafted 16 KB inputs now 1–51 ms (were up to ~1 s or a crash); frontend logic tests 24/24 incl. `linkToken.test.ts`; `dev-bootstrap` refuses a remote URL.

**Not yet done:** Maven reload (Spring Boot 3.5.16) and the full backend suite in IntelliJ; `npm test` on the PC; Docker image rebuild. Open decisions are listed at the end of SECURITY_AUDIT.md (KNOWN_ISSUES #61–66).

## Web app improvements — CODE COMPLETE, awaiting PC run (2026-12-01)

**Completed (code, ADR-034):** quick search (Ctrl+K or `/`) for screens, services and applications; sidebar icons and live counts of active incidents and open anomalies; signing out in one tab signs out all tabs and clears their data, signing in carries over; every screen loaded on first use with a loading bar; recovery screen instead of a blank page when a screen fails, with a reload prompt after an upgrade; tab titles per screen and organization; skip link, focus moved to the content and new screens announced to screen readers; scroll position kept per screen; offline notice.

**Tests executed:** real `tsc` against the PC's installed packages (React Router 7.18, MUI 7.3, TanStack Query 5.108): no errors (and a planted error is caught). Logic tests 38/38 in the cloud shim, incl. 14 new (`commandSearch`, `appErrors`, `sessionChannel`).

**Not yet done:** `npm test` and a look in the browser on the PC: quick search, the sidebar counts, signing out with two tabs open.

## Demo data generator (2026-12-01)

`scripts/demo_data.py` (DEVELOPMENT.md): three applications, seven services, 150 minutes of history and three live incidents through the real OTLP endpoint. Verified in the cloud: every OTLP message parses against the OTLP schema (traces, logs, metrics; no orphan spans; six service-to-service edges); the ML service's own detection run over the simulated minutes finds each incident three minutes after it starts (payment database p95 22 ms to 3 s, critical; inventory errors 53%, critical; mobile traffic down 90%, high) and no false alarms in the history; the full script runs against a stand-in API (setup, keys, alert rules, history, live loop, re-run fills only the gap). **Not yet run against the real backend.**

## Service levels, error tracking, daily patterns — CODE COMPLETE, awaiting PC run (2026-12-02)

**Completed (code, ADR-035–037):**
- **SLOs and error budgets:** availability and latency objectives per service or endpoint over 7–30 days; budget left, burn rates (1 h, 6 h, 24 h), time to exhaustion, burn-down chart; burn-rate alert rules (multi-window) and a one-click recommended pair; *Service levels* screens.
- **Error tracking:** every error line fingerprinted at ingestion and grouped into issues (exception type + application frames, or logger + message shape); counts per hour, first/last version, regressions; resolve, ignore, reopen, assign; *Errors* screens with trends and raw occurrences linked to traces.
- **Daily and weekly patterns:** detection compares with the same time yesterday and a week ago and suppresses a change only when both days agree; the Anomalies screen counts such series.
- Demo data creates three SLOs (one with burn-rate alerts); its exceptions fill the Errors screen.

**Tests executed (cloud):** migrations V18–V19 applied to PostgreSQL 16 by `verify_migrations.sh` with new isolation and constraint checks; SLO counting and burn-down SQL, and every error-issue statement (upsert, regression, ignore, list, trends, summary, detail) run against real tables; offline Java check (no errors); grouping logic run directly (Java, Node, Python stacks; bounded input: 100 KB crafted line in 5 ms); ML tests 28/28 for detection, service and contract (incl. 6 new); frontend logic tests 50/50 (12 new); demo data against the stand-in API (SLOs and recommended alerts created); the ML detection simulation over the demo world unchanged (all three incidents, no false alarms). Real `tsc` on the PC: no errors.

**Not yet done:** the backend suite in IntelliJ (new: `SloMathTest`, `ErrorGroupingTest`, extended alert, retention, processor and anomaly tests); `pytest` in the ML service on the PC; `npm test`; a live look with the demo data (Service levels, Errors, burn-rate alerts).


## Replay and one-command start — DONE, verified end to end in the cloud (2026-12-02)

**Completed (ADR-038):**
- **Replay:** detection over a stored period (15 min–72 h; everything, one application or one service; low/medium/high sensitivity) on a background thread; live rules for anomalies and incidents followed minute by minute; root-cause analysis of each incident found; results in their own tables (`replay_runs`, `replay_incidents`, `replay_anomalies`, V20) so nothing live changes and nobody is notified; cancel, delete, the newest 20 kept; *Replay* screens (list, start dialog, progress, results with likely causes and anomalies).
- `demo_data.py --past-incidents`: the three demo incidents loaded as past data at once.
- `scripts/start-dev.ps1`: database container, ML service and web app in one command on Windows; `-Stop`.
- `verify_migrations.sh` now fails for any table with an `organization_id` that lacks forced row-level security.
- Fixes found on the way: the CI failures of run #22 (SLO rounding, retention count); the same rounding in the web app's budget and SLI formatting.

**Tests executed (cloud), with the backend's real dependencies from the PC's Maven cache:** the **whole backend suite, 362/362**, including the end-to-end journey against PostgreSQL 16 (now with a replay: queued → done, the anomaly and incident found, analysis present, no live incident or alert created, validation errors, cross-tenant 404s) and the new `ReplayEngineTest`; migrations V1–V20 and the new isolation checks; the frontend's replay helpers (8 tests) and formatting; real `tsc` on the PC: no errors. **End to end with the real detection code:** the backend running against PostgreSQL, the ML service's own detection code behind a small HTTP server, `demo_data.py --past-incidents` loaded, then a replay of the hour: 7 services, 60 minutes, 3,660 series judged in about 6 seconds; it found the deployment/supplier incident (likely causes: slow database queries 0.90, pool exhaustion 0.85, deployment of 2.5.0 0.75) and the mobile traffic drop. **Replay matches live detection:** after a real 30-minute live run of the demo, replaying the same period found the same two incidents with the same titles and services, each starting within a minute of the live one, and the same leading hypotheses (pool exhaustion 0.60/0.65, failing downstream dependency; for the traffic drop only weak hypotheses, live and replayed, see KNOWN_ISSUES #73). The run also corrected the demo guide: the supplier outage joins the first incident (same application) rather than opening its own.

**Not yet done:** `start-dev.ps1` has not been run on Windows (no PowerShell in the cloud); the web app's replay screens have not been looked at in a browser; `npm test` on the PC.
