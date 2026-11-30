# PulseOps — Deployment

PulseOps runs from one codebase in two ways:

| | Self-hosted | Cloud SaaS |
|---|---|---|
| Who operates it | Your team, on your own machine or server | A provider running one installation for many organizations |
| Tenancy | Usually one or a few organizations | Many organizations, isolated by membership checks and PostgreSQL row-level security |
| How it is installed | `deployment/docker-compose.yml` | The same images, behind a TLS load balancer, with a managed PostgreSQL |
| Configuration | `deployment/.env` | The same environment variables, from the platform's secret store |

Nothing in the code differs between the two: every address, secret and limit comes from environment variables. There are no hardcoded URLs or secrets.

> **Status.** Verified on 2026-11-30 on Windows with Docker Desktop (Compose v5.6.1): all four images built from source, every service healthy, and a sample application sending OpenTelemetry data through the web container. Not yet tested on Linux servers or behind a TLS proxy.

## 1. What runs

```
 browser / instrumented apps
            │  http://localhost:8088  (or your HTTPS proxy)
            ▼
 ┌──────────────────────────┐
 │ web  (nginx, unprivileged)│  static UI; proxies /api and /otlp
 └────────────┬─────────────┘
              ▼
 ┌──────────────────────────┐      ┌───────────────────────┐
 │ backend (Spring Boot)     │────► │ ml (FastAPI)           │
 │ API, ingestion, jobs      │      │ anomaly detection      │
 └────────────┬─────────────┘      └───────────────────────┘
              ▼
 ┌──────────────────────────┐
 │ postgres 16 (volume)      │
 └──────────────────────────┘
```

Only `web` publishes a port, and by default only on `127.0.0.1`. PostgreSQL, the backend and the ML service are reachable only inside the Compose network.

Memory limits: PostgreSQL 512 MB, backend 1 GB (heap is 70 % of that), ML 256 MB, web 64 MB — about 1.8 GB in total, which leaves room on an 8 GB machine.

## 2. Install (self-hosted)

Requirements: Docker Engine 24+ with Compose v2.24+ (Docker Desktop on Windows/macOS), about 3 GB of disk for images, internet access for the first build.

**Linux / macOS**

```bash
git clone https://github.com/<your-account>/PULSEOPS.git
cd PULSEOPS/deployment
./init-env.sh               # creates .env with four new random secrets
                            # (add --no-email for an install without SMTP)
docker compose up -d --build
docker compose ps          # wait until every service says "healthy"
```

**Windows (PowerShell)**

```powershell
cd F:\PULSEOPS\deployment
Set-ExecutionPolicy -Scope Process Bypass
./init-env.ps1              # creates .env with four new random secrets
                            # (add -NoEmail for an install without SMTP)
docker compose up -d --build
docker compose ps
```

The first build downloads base images and dependencies and takes several minutes. Then open <http://localhost:8088>, register, and follow the onboarding steps.

**Email.** With `PULSEOPS_REQUIRE_EMAIL_VERIFICATION=true` (the default) the backend needs SMTP and refuses to start without it, so that nobody is left unable to verify their account. Either:

- copy `smtp.env.example` to `smtp.env` and fill in your mail server, or
- set `PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false` for a private install without email (password-reset emails then cannot be sent; an owner can still manage members).

## 3. Environment variables

`deployment/.env.example` lists every variable the stack uses. The full list of backend variables, with defaults, is in [DEVELOPMENT.md](DEVELOPMENT.md#environment-variables).

| Variable | Required | Purpose |
|---|---|---|
| `POSTGRES_SUPERUSER_PASSWORD` | yes | PostgreSQL superuser; used only by the first-start script and for maintenance |
| `PULSEOPS_DB_PASSWORD` | yes | Password of `pulseops_app`, the role the backend connects as (not a superuser, no `BYPASSRLS`) |
| `PULSEOPS_JWT_SECRET` | yes | Signs access tokens; base64, ≥ 32 bytes decoded. Changing it signs everyone out |
| `PULSEOPS_ML_SECRET` | yes | Shared secret between backend and ML service, ≥ 32 characters |
| `PULSEOPS_PUBLIC_URL` | | Address people use in the browser; used in email links and as the allowed web origin |
| `PULSEOPS_INGEST_PUBLIC_URL` | | Address instrumented applications send telemetry to; shown in setup guides |
| `PULSEOPS_BIND_ADDRESS` / `PULSEOPS_HTTP_PORT` | | Where the web container listens on the host (default `127.0.0.1:8088`) |
| `PULSEOPS_TRUSTED_PROXY` | | CIDR of a reverse proxy in front of `web` whose `X-Forwarded-For` is trusted |
| `PULSEOPS_COOKIE_SECURE` | | Keep `true`; only `http://localhost` or HTTPS work with it |
| `PULSEOPS_REQUIRE_EMAIL_VERIFICATION` | | See *Email* above |
| `PULSEOPS_RETENTION_*_DAYS` | | Default retention; organizations can override it in Settings |
| `SPRING_MAIL_*` (in `smtp.env`) | | SMTP server |

Secrets are never committed: `.env` and `smtp.env` are in `.gitignore`.

## 4. Serving other machines (HTTPS)

Browsers only keep the sign-in cookie over HTTPS (or on `localhost`), and integration keys and passwords must not cross a network in clear text. To serve other machines, put a TLS proxy in front of the `web` container. A minimal [Caddy](https://caddyserver.com/) configuration (free, obtains certificates automatically):

```
pulseops.example.com {
    reverse_proxy 127.0.0.1:8088
}
```

Then set `PULSEOPS_PUBLIC_URL` and `PULSEOPS_INGEST_PUBLIC_URL` to `https://pulseops.example.com` and run `docker compose up -d` again. If the proxy runs on another host, set `PULSEOPS_BIND_ADDRESS` to the interface it connects to and `PULSEOPS_TRUSTED_PROXY` to its address, so client addresses (rate limits, audit log) come from the proxy's `X-Forwarded-For` and cannot be forged by clients.

The web container sends `Strict-Transport-Security` (one year). Browsers honour it only over HTTPS, so `http://localhost:8088` is unaffected; once a domain is served over HTTPS, browsers will refuse plain HTTP for it for a year — serve that domain only over HTTPS from then on.

For a SaaS installation the same applies, with the provider's load balancer as the proxy. Several backend instances can share one database: background jobs (detection, alerts, retention) take a lease and run on one instance at a time (ADR-032). Rate limits are still counted per instance (KNOWN_ISSUES #51), so with N instances a client can reach up to N times the configured limit.

## 5. Connecting applications

Setup guides in the UI already show the ingestion address from `PULSEOPS_INGEST_PUBLIC_URL`. Through the web container:

- REST: `POST <ingest-url>/api/v1/ingest/v1/events` with header `X-PulseOps-Key`
- OpenTelemetry (OTLP/HTTP, protobuf): `OTEL_EXPORTER_OTLP_ENDPOINT=<ingest-url>/otlp`

An application running in another Compose project on the same machine can use `http://host.docker.internal:8088` (Docker Desktop) or join the `pulseops_default` network and use `http://web:8080`.

## 6. Health checks

| Check | How |
|---|---|
| Everything | `docker compose ps` — each service reports `healthy` |
| Backend | `docker compose exec backend wget -qO- http://127.0.0.1:8080/actuator/health` → `{"status":"UP"}` |
| ML service | `docker compose exec ml python -c "import urllib.request;print(urllib.request.urlopen('http://127.0.0.1:8500/health').read())"` |
| Detection, alerts, retention jobs | In the UI: Anomalies (detection status), Alerts (evaluator status); `GET /api/v1/organizations/{id}/retention/status` |
| Logs | `docker compose logs -f backend` |

`/actuator` is not proxied by `web`, so health details are not exposed publicly.

## 7. Backup and restore

All state is in PostgreSQL (the `pulseops_pgdata` volume). Back up nightly and before every upgrade.

```bash
# Backup (custom format, compressed)
docker compose exec -T postgres pg_dump -U pulseops_app -Fc pulseops > pulseops_$(date +%F).dump

# Restore into a fresh install: start only the database, then restore and start the rest
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U pulseops_app -d pulseops --clean --if-exists < pulseops_2026-11-29.dump
docker compose up -d
```

**Windows PowerShell:** do not use `>` or `<` with dump files — PowerShell re-encodes the bytes and corrupts them. Copy through the container instead:

```powershell
# Backup
docker compose exec postgres pg_dump -U pulseops_app -Fc -f /tmp/pulseops.dump pulseops
docker compose cp postgres:/tmp/pulseops.dump ".\pulseops_$(Get-Date -Format yyyy-MM-dd).dump"

# Restore
docker compose up -d postgres
docker compose cp .\pulseops_2026-11-29.dump postgres:/tmp/pulseops.dump
docker compose exec postgres pg_restore -U pulseops_app -d pulseops --clean --if-exists /tmp/pulseops.dump
docker compose up -d
```

Backups contain webhook URLs and other tenant data in clear text (KNOWN_ISSUES #48): store them encrypted.

## 8. Upgrade

```bash
docker compose exec -T postgres pg_dump -U pulseops_app -Fc pulseops > before-upgrade.dump
git pull
docker compose up -d --build
docker compose logs -f backend      # Flyway applies new migrations on start
```

Migrations only move forward. If an upgrade fails, stop the stack, restore `before-upgrade.dump` and check out the previous version.

## 9. Stop, reset, uninstall

```bash
docker compose stop                 # stop, keep data
docker compose down                 # remove containers, keep data
docker compose down -v              # remove containers AND the database volume — deletes all data
```

## 10. Security checklist for a deployment

- [ ] All four secrets generated randomly and different from each other
- [ ] `.env` and `smtp.env` readable only by the operator, never committed
- [ ] HTTPS in front of `web` for any non-localhost access; `PULSEOPS_COOKIE_SECURE=true`
- [ ] Only the `web` port reachable from outside; PostgreSQL not published
- [ ] Nightly encrypted backups, restore tested
- [ ] Email verification on with working SMTP for multi-user or SaaS installs
- [ ] Images rebuilt regularly for base-image security updates (`docker compose build --pull`); the web image follows nginx's maintained `stable` line
- [ ] Outbound traffic from the backend to private and metadata addresses blocked at the firewall (defence against DNS rebinding of webhook targets, KNOWN_ISSUES #49)
- [ ] Never run `dev-bootstrap` against a shared installation: its demo password is public (the script refuses non-local addresses unless forced)
- [ ] Backend on a supported Spring Boot line (3.5.16 is the last open-source 3.5 release, KNOWN_ISSUES #61)
