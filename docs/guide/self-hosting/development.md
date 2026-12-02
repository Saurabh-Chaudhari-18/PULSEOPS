# Development setup

Run PulseOps from source to change it, debug it, or run its tests. Each part runs on its own, so on an 8 GB machine you start only what you need.

## Prerequisites

| Tool | Version |
|---|---|
| Java (JDK) | 21 or later |
| Maven | 3.9 or later (IntelliJ IDEA bundles one) |
| Node.js | 22.12 or later (or 20.19 or later), with npm 10 |
| Python | 3.11 or later |
| PostgreSQL | 16 (Docker is the easy way) |

## The repository

| Folder | What's in it |
|---|---|
| `backend/` | The Spring Boot backend; database migrations in `src/main/resources/db/migration` |
| `ml-service/` | The FastAPI anomaly-detection service |
| `frontend/` | The React web app, and the nginx configuration of the web container |
| `deployment/` | Docker Compose, settings templates, the database's first-start script |
| `examples/order-service/` | A sample Spring Boot service to connect with the Java agent |
| `scripts/` | Bootstrap, demo data, migration checks, the documentation builder |
| `docs/` | Design documents (architecture, decisions, API, security) and this guide (`docs/guide`) |
| `performance/jmeter/` | The load-test plan |

## One command on Windows

Once the database container exists, the ML service has its `.venv` and you have run the backend from IntelliJ once, this starts everything but the backend:

```powershell
.\scripts\start-dev.ps1
```

| Step | What it does |
|---|---|
| Database | Starts Docker Desktop if it isn't running, then the `pulseops-pg` container on port 5433. If the container doesn't exist, it creates it with the `pulseops_app` role and the `pulseops_dev` and `pulseops_it` databases. |
| ML service | Opens a window that creates `.venv` if missing, installs packages when `requirements*.txt` changed, and runs it on port 8500. The secret comes from `PULSEOPS_ML_SECRET`, else from your IntelliJ run configuration, else it asks; it is passed to the window through its environment, never on a command line. |
| Web app | Opens a window that runs `npm install` when `package-lock.json` changed, then `npm run dev` on port 5173, pointed at the backend. |
| Backend | Asks you to start `PulseOpsApplication` in IntelliJ and waits up to 3 minutes for it. |

Options: `-BackendPort 8080` if your backend uses another port (default 18080), `-SkipMl`, `-SkipWeb`. `.\scripts\start-dev.ps1 -Stop` stops the ML service, the web app and the database container (its data is kept).

The rest of this page does the same steps by hand.

## 1. Database

With Docker (about 40 MB of memory when idle):

```bash
docker run -d --name pulseops-pg -e POSTGRES_PASSWORD=postgres -p 5433:5432 postgres:16-alpine
docker exec pulseops-pg psql -U postgres \
  -c "CREATE ROLE pulseops_app LOGIN PASSWORD 'dev_only_password'" \
  -c "CREATE DATABASE pulseops_dev OWNER pulseops_app" \
  -c "CREATE DATABASE pulseops_it OWNER pulseops_app"
```

`pulseops_dev` is for running the app, `pulseops_it` for tests. The backend creates its tables itself on start.

## 2. Backend

In IntelliJ IDEA, open `backend/pom.xml` as a project, then run `PulseOpsApplication` with these environment variables (**Run → Edit Configurations → Environment variables**):

```text
SPRING_PROFILES_ACTIVE=dev
PULSEOPS_PORT=8080
PULSEOPS_DB_URL=jdbc:postgresql://localhost:5433/pulseops_dev
PULSEOPS_DB_USER=pulseops_app
PULSEOPS_DB_PASSWORD=dev_only_password
PULSEOPS_JWT_SECRET=<generate below>
PULSEOPS_ML_SECRET=<any 32+ characters, the same for the ML service>
PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false
PULSEOPS_COOKIE_SECURE=false
PULSEOPS_PUBLIC_URL=http://localhost:5173
PULSEOPS_INGEST_PUBLIC_URL=http://localhost:8080
```

Generate a JWT secret once:

```powershell
$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

```bash
openssl rand -base64 48
```

Wait for `Started PulseOpsApplication`. The `dev` profile writes emails to the log (`DEV MAIL`) instead of sending them.

From a terminal instead: `cd backend && mvn spring-boot:run -Dspring-boot.run.profiles=dev` with the same variables exported.

## 3. ML service

```powershell
cd ml-service
python -m venv .venv
.\.venv\Scripts\Activate.ps1          # Linux/macOS: . .venv/bin/activate
pip install -r requirements-dev.txt
$env:PULSEOPS_ML_SECRET = "<the same value as the backend>"
uvicorn --factory app.main:create_app --host 127.0.0.1 --port 8500
```

You can skip it while working on anything other than detection, incidents and root-cause analysis.

## 4. Web app

```bash
cd frontend
npm install
npm run dev          # http://localhost:5173
```

The dev server passes `/api` to `http://localhost:8080`. If your backend uses another port, set `PULSEOPS_BACKEND_URL` first (PowerShell: `$env:PULSEOPS_BACKEND_URL = "http://localhost:18080"`).

## 5. Data to look at

- `python scripts/demo_data.py --url http://localhost:8080` creates three applications with realistic traffic and three live problems; add `--past-incidents` to load them as past data at once and find them with [Replay](../product/replay.md). See [Demo data](../get-started/demo-data.md).
- `examples/order-service` is a real Spring Boot service to run with the OpenTelemetry Java agent; its README walks through it.

## Tests

| Part | Command | Notes |
|---|---|---|
| Backend | `cd backend && mvn test` | Two database tests run only with `PULSEOPS_TEST_DB_URL`, `_USER` and `_PASSWORD` set (below) |
| ML service | `cd ml-service && python -m pytest` | |
| Web app | `cd frontend && npm test` | Also `npm run typecheck` and `npm run build` |
| Migrations and row-level security | `scripts/verify_migrations.sh` | Needs `psql` and a scratch database |
| Documentation | `python scripts/build_docs.py --check` | Fails on broken links |

For the database tests (IntelliJ: your JUnit run configuration → Environment variables):

```text
PULSEOPS_TEST_DB_URL=jdbc:postgresql://localhost:5433/pulseops_it
PULSEOPS_TEST_DB_USER=pulseops_app
PULSEOPS_TEST_DB_PASSWORD=dev_only_password
```

One of them boots the whole application and walks the journey from registration to a connected service, including cross-tenant and CSRF checks.

Run the suites one at a time on a low-memory machine.

## Conventions

- **Schema changes** are a new Flyway migration. Never edit a migration that has been applied; never use `ddl-auto=update`.
- **Modules** expose an `api` and a `service` package; no module reads another's tables directly.
- **SQL is parameterised**, always.
- **Every tenant table** gets `FORCE ROW LEVEL SECURITY` and a policy; `verify_migrations.sh` checks it.
- **Significant decisions** get an entry in `docs/DECISIONS.md`.

## The documentation

This guide is written in Markdown in `docs/guide`, readable on GitHub as it is. `docs/guide/nav.json` sets the order of pages in the sidebar. To build the single-file site:

```bash
python scripts/build_docs.py           # writes docs/site/index.html
python scripts/build_docs.py --check   # also fails on broken links or pages missing from nav.json
```

It needs only Python, no packages. Open `docs/site/index.html` straight from disk. Beyond standard Markdown, pages can use GitHub callouts (`> [!NOTE]`, `[!TIP]`, `[!IMPORTANT]`, `[!WARNING]`, `[!CAUTION]`), `<kbd>` keys, and `:::cards` blocks for link cards.
