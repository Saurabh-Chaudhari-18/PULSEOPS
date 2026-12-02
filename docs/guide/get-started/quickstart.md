# Quickstart

Run PulseOps on your own computer with Docker in about ten minutes, create your account, and get to the point where you can connect a service.

> [!NOTE]
> This quickstart sets PulseOps up for **one person on one machine**, without email. To install it for a team, with HTTPS and email, follow [Install for your team](../self-hosting/install.md) instead.

## Before you start

You need:

- **Docker** with Compose v2.24 or newer: Docker Desktop on Windows or macOS, Docker Engine on Linux.
- About **3 GB of free disk** for the images and **2 GB of free memory** while it runs.
- **Git**, to download PulseOps.
- An internet connection for the first build (it downloads base images and dependencies).

## 1. Download PulseOps

```bash
git clone https://github.com/Saurabh-Chaudhari-18/PULSEOPS.git
cd PULSEOPS/deployment
```

## 2. Create the settings file

A script creates `deployment/.env` with four new random secrets: the database superuser password, the application database password, the token-signing secret and the secret shared with the ML service.

**Windows (PowerShell)**

```powershell
Set-ExecutionPolicy -Scope Process Bypass
./init-env.ps1 -NoEmail
```

**Linux or macOS**

```bash
./init-env.sh --no-email
```

`-NoEmail` (or `--no-email`) turns off email verification so you can sign in without a mail server. Never share or commit the `.env` file.

## 3. Start PulseOps

```bash
docker compose up -d --build
```

The first build takes several minutes. Then check that all four containers are healthy:

```bash
docker compose ps
```

```text
NAME       SERVICE    STATUS
...        postgres   Up (healthy)
...        backend    Up (healthy)
...        ml         Up (healthy)
...        web        Up (healthy)
```

> [!TIP]
> If `backend` stays in `starting` for more than two minutes, look at its log with `docker compose logs backend`. The most common causes are in [Troubleshooting](../self-hosting/troubleshooting.md).

## 4. Create your account

1. Open <http://localhost:8088>.
2. Select **Create an account** and enter your name, email and a password of at least 12 characters.
3. Sign in.
4. Name your **organization**: the workspace that holds your applications and your team. You become its owner.

## 5. Connect something

You now have an empty organization. Choose one:

:::cards
- [Connect your first service](first-service.md) — Your own application, step by step.
- [Load demo data](demo-data.md) — Three ready-made applications and live incidents to explore every screen.
:::

## Stopping and starting

| Task | Command (in `deployment`) |
|---|---|
| Stop, keep data | `docker compose stop` |
| Start again | `docker compose up -d` |
| See logs | `docker compose logs -f backend` |
| Remove everything, **including all data** | `docker compose down -v` |

## What is running

| Container | Role | Reachable from |
|---|---|---|
| `web` | Serves the app and forwards `/api` and `/otlp` to the backend | `http://localhost:8088` (this computer only) |
| `backend` | API, ingestion, background jobs | Inside Docker only |
| `ml` | Anomaly detection | Inside Docker only |
| `postgres` | All data, in the `pulseops_pgdata` volume | Inside Docker only |

Applications on the same computer send telemetry to `http://localhost:8088/otlp` (OpenTelemetry) or `http://localhost:8088/api/v1/ingest/v1/events` (REST).
