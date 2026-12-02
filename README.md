# PulseOps

**Application observability and incident intelligence, self-hosted or as a service.**

PulseOps watches the applications you already run. Connect a service with the OpenTelemetry Java agent, any OpenTelemetry SDK, or a plain REST call, and PulseOps shows its API traffic, latency, errors, logs, traces and database calls in one place. It learns each service's normal behaviour, flags what departs from it, groups related findings into incidents, and ranks likely root causes with the evidence behind each one.

Everything is free and open source. No paid AI APIs, no hosted dependencies.

> **Status:** feature-complete for v1 in code (phases 0–19). Phases 0–13 and the first frontend screens are verified on a developer PC; phases 14–19, the remaining screens and the Docker images are written and checked in the build workspace but still need their first full run on a PC. Load-test numbers have not been measured yet. See [IMPLEMENTATION_STATUS](docs/IMPLEMENTATION_STATUS.md) for exactly what has been run where. PulseOps is **not** claimed to be production-ready.

## What it does

| Area | What you get |
|---|---|
| **Onboarding** | Organizations, projects and services; a setup guide per technology; integration keys shown once, with expiry, rotation and revocation; a service only counts as connected once real telemetry arrives |
| **Monitoring** | Overview of what needs attention; per-service throughput, error rate, p50/p95/p99 latency, endpoints, JVM runtime; database statements, slow and failed calls, connection pool |
| **Logs and traces** | Searchable logs with level histogram; trace search and span waterfall; logs ↔ traces ↔ database calls linked |
| **Dependency map** | Which services call which, and which databases, queues and external APIs they depend on, with call rate, failures and latency per connection |
| **Deployments** | New versions detected from OpenTelemetry's `service.version`, announced from CI pipelines, or recorded by hand; shown on charts and used in root-cause analysis |
| **Anomaly detection** | Robust statistics in a small Python service, compared against each service's own recent baseline and the same time yesterday and a week ago, with guards against noise |
| **Replay** | Detection run again over any past period of stored telemetry, minute by minute, with root-cause analysis of what it finds; nothing live changes |
| **Incidents** | Related anomalies grouped automatically; lifecycle, comments, timeline and evidence; manual incidents too |
| **Root cause analysis** | Ten evidence-based rules (including "deployed just before the problem") produce ranked hypotheses with bounded confidence; similar past incidents found by TF-IDF |
| **Alerts** | Threshold rules on services or incidents; email, webhook and Slack delivery with retries and history |
| **Service levels** | Availability and latency objectives with error budgets, burn rates and multi-window burn-rate alerts |
| **Error tracking** | Exceptions and error lines grouped into issues with trends, versions, regressions, owners and status |
| **Analytics** | Organization traffic, endpoint ranking, MTTA/MTTR, reliability per service |
| **Administration** | Roles (owner, admin, member, viewer), audit log, data retention per type |

## Architecture

```
 instrumented apps ──OTLP/HTTP or REST──►┐
                                         ▼
 browser ──► web (nginx: UI, /api, /otlp) ──► backend (Spring Boot) ──► PostgreSQL 16 (row-level security)
                                                     │
                                                     └──► ml-service (FastAPI, anomaly detection)
```

A modular Spring Boot monolith (Java 21), a stateless Python ML service and a React single-page app over one PostgreSQL database. Tenants are separated twice: by membership checks on every request and by PostgreSQL `FORCE ROW LEVEL SECURITY` on every tenant table. Details: [ARCHITECTURE](docs/ARCHITECTURE.md), [SECURITY](docs/SECURITY.md).

## Quick start (Docker)

```bash
cd deployment
./init-env.sh --no-email      # Windows: ./init-env.ps1 -NoEmail  — creates .env with random secrets
docker compose up -d --build
```

Open <http://localhost:8088>. Email verification needs SMTP (`smtp.env`) or `PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false`. Full guide, Windows commands, HTTPS, backups and upgrades: [DEPLOYMENT](docs/DEPLOYMENT.md).

## Development

Runs on an 8 GB machine without Docker: PostgreSQL, the backend, the ML service and the Vite dev server started individually. On Windows, `.\scripts\start-dev.ps1` starts the database, ML service and web app in one go. See [DEVELOPMENT](docs/DEVELOPMENT.md).

| Component | Stack | Tests |
|---|---|---|
| `backend/` | Java 21, Spring Boot 3.5, Spring Security, JPA + JDBC, Flyway | `mvn test` (JUnit 5, Mockito; real-PostgreSQL isolation and end-to-end journey tests) |
| `ml-service/` | Python 3.12, FastAPI, NumPy | `python -m pytest` |
| `frontend/` | React 19, TypeScript, Vite 7, MUI 7, TanStack Query 5, React Router 7 | `npm run typecheck`, `npm test` (Vitest) |
| `examples/order-service/` | Sample Spring Boot app with fault injection | Used for the live end-to-end check |
| `performance/jmeter/` | JMeter plan | See [PERFORMANCE](docs/PERFORMANCE.md) |

## Repository layout

| Path | Contents |
|---|---|
| `backend/` | API, ingestion (REST and OTLP), processing, monitoring read models, detection job, incidents, RCA, alerts, analytics, retention |
| `ml-service/` | Anomaly detection service |
| `frontend/` | Web app |
| `deployment/` | Docker Compose stack, environment templates, PostgreSQL first-start script |
| `scripts/` | Development helpers (bootstrap, status, migration verification) |
| `examples/` | Sample instrumented application |
| `performance/` | Load-test plan |
| `docs/` | The user guide (`guide/`, built into `site/index.html`); product, architecture, security, API, database, decisions, status, known issues |

## Documentation

**User guide:** open [`docs/site/index.html`](docs/site/index.html) in a browser (it works straight from disk, no server needed), or read the same pages on GitHub in [`docs/guide`](docs/guide/index.md). It covers getting started, every screen, administration, sending data from any language, step-by-step workflows, self-hosting and the full API reference. Rebuild it after editing a page with `python scripts/build_docs.py`.

**Engineering documents:** [PRD](docs/PRD.md) · [Architecture](docs/ARCHITECTURE.md) · [Security](docs/SECURITY.md) · [API](docs/API.md) · [Database](docs/DATABASE.md) · [Development](docs/DEVELOPMENT.md) · [Deployment](docs/DEPLOYMENT.md) · [Performance](docs/PERFORMANCE.md) · [Decisions](docs/DECISIONS.md) · [Implementation status](docs/IMPLEMENTATION_STATUS.md) · [Known issues](docs/KNOWN_ISSUES.md) · [Contributing](CONTRIBUTING.md)

## Security

Please report vulnerabilities privately to the maintainers rather than in public issues. The controls in place and the known gaps are listed in [SECURITY](docs/SECURITY.md).
