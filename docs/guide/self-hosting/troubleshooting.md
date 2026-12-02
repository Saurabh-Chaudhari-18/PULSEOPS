# Troubleshooting

Find the symptom, then the fix. Most problems are an address, a key or a missing setting.

## First checks

```bash
cd deployment
docker compose ps                       # every service "healthy"?
docker compose logs --tail 100 backend  # the backend says why it is unhappy
```

## Starting up

| Symptom | Cause and fix |
|---|---|
| Backend exits: *PULSEOPS_JWT_SECRET is not set* | The secret is missing. Run `init-env` (Docker) or set it: `openssl rand -base64 48`. |
| *PULSEOPS_JWT_SECRET must decode to at least 32 bytes* / *must be base64-encoded* | Generate a new one as above; don't type one by hand. |
| *Email verification is required … but no SMTP server is configured* | Add `smtp.env` ([Email](email.md)), or set `PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false`. |
| Backend can't connect to the database: *password authentication failed for user "pulseops_app"* | `.env` was recreated after the database volume. The database only accepts the passwords it was created with. Restore the old `.env`, or start over with `docker compose down -v` (deletes all data). |
| Backend is *unhealthy* for a long time on first start | Migrations run on first start; give it a minute. Then read the backend log. |
| ML service exits: *PULSEOPS_ML_SECRET must be set to at least 32 characters* | Set the same secret as the backend's. |
| `docker compose up` fails: *Set PULSEOPS_… in deployment/.env* | `.env` is missing that line. Compare with `.env.example`. |
| Port 8088 already in use | Set `PULSEOPS_HTTP_PORT` to a free port in `.env`, and update `PULSEOPS_PUBLIC_URL` and `PULSEOPS_INGEST_PUBLIC_URL` to match. |

## Signing in

| Symptom | Cause and fix |
|---|---|
| Signed in, then immediately signed out again | The sign-in cookie wasn't kept: you're on `http://` from another machine. Use HTTPS ([HTTPS and remote access](https.md)). |
| `404` on `/api/v1/auth/login` (development) | The Vite dev server proxies to `http://localhost:8080` by default. If your backend runs on another port, set `PULSEOPS_BACKEND_URL` before `npm run dev`, for example `$env:PULSEOPS_BACKEND_URL = "http://localhost:18080"`. |
| *Too many attempts* after a few failed sign-ins | Sign-in is rate limited per email and address. Wait five minutes. |
| The verification email never arrives | Check SMTP ([Email](email.md)); in the `dev` profile the link is in the backend log under `DEV MAIL`. |
| Links in emails point to the wrong address | Set `PULSEOPS_PUBLIC_URL`. |
| A screen says *PulseOps has been updated* | A new version was deployed while the tab was open. Select **Reload**. |

## Data doesn't arrive

Open the service's **Connection** tab first. It shows whether anything arrived and, under *Last rejected data*, why the last data was refused.

| Symptom | Cause and fix |
|---|---|
| `401 INVALID_CREDENTIAL` | The key is wrong or incomplete. Keys are `po_` plus 43 characters, with no spaces or angle brackets. |
| `401 CREDENTIAL_REVOKED` / `CREDENTIAL_EXPIRED` | Create a new key. |
| `404 UNKNOWN_SERVICE` | With a project-wide key, `service.name` must match a service in that application. Check the spelling, and that the service exists. |
| `403 SERVICE_SCOPE_MISMATCH` | A service-scoped REST key named a different service. |
| `403 INGESTION_DISABLED` / `SERVICE_ARCHIVED` / `PROJECT_ARCHIVED` | Turn ingestion on, or restore the service or application. |
| `415` from an OpenTelemetry exporter | Set `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf`; gRPC and JSON aren't accepted. |
| `404` from an OpenTelemetry exporter for every request | The endpoint lacks `/otlp` (`http://host:8088/otlp`), or a per-signal endpoint lacks `/v1/traces`. |
| `413 PAYLOAD_TOO_LARGE` | Enable gzip on the exporter; send smaller batches. |
| `429` / `503` | Over the per-key rate, or the queue is full. Senders should wait for `Retry-After`; see [Sizing and scaling](scaling.md). |
| Connection refused from a container | `localhost` inside a container is the container itself. Use `host.docker.internal:8088` or the Compose network. |
| Accepted, but nothing on screen | Check the sender's clock: data more than 7 days old or 5 minutes in the future is dropped. Check the screen's time range. |
| Requests but no endpoints | Only **server** spans with an HTTP method count as requests. Client-only instrumentation shows up in traces and the dependency map. |
| Endpoints show raw URLs with IDs | The framework didn't set `http.route`. PulseOps templates numeric and UUID-like segments; others (names, slugs) stay as sent. |
| No runtime charts | The runtime section needs the OpenTelemetry Java agent 2.x metric names. Other runtimes' metrics are stored but not charted. |

## Detection and alerts

| Symptom | Cause and fix |
|---|---|
| No anomalies at all | **Respond → Anomalies** says whether detection runs. *The last detection run failed* means the ML service is down or the secrets differ. Also: detection needs 30 minutes of history per series. |
| Too many anomalies at the same time each day | A daily pattern the service has less than a week of history for. Detection learns it once yesterday and a week ago both show it; until then dismiss them, or set `PULSEOPS_ANOMALY_SENSITIVITY=low`. |
| An alert rule never fires | The window has fewer requests than **Minimum requests in the window** (default 20), the rule is off, or `PULSEOPS_ALERTS_ENABLED=false`. |
| A webhook channel can't be saved | Targets must be `https://` and can't contain a user name or password in the URL. |
| **Send test** or deliveries fail with *Blocked: … resolves to an internal address* | Targets on internal networks are refused. Use a public HTTPS address, or set `PULSEOPS_ALLOW_PRIVATE_WEBHOOKS=true` on a trusted network. |
| Deliveries fail | **Alerts → History** shows the error of every attempt. |

## Operations

| Symptom | Cause and fix |
|---|---|
| A restored dump is corrupt (Windows) | It went through PowerShell's `>`. Use the `docker compose cp` method in [Backups and upgrades](backups-and-upgrades.md). |
| The disk fills up | Shorten raw retention; check **Set up → Settings → Data retention** for the biggest data types. |
| Slow screens over long ranges | Shorter ranges, more database memory. See [Sizing and scaling](scaling.md). |

## Still stuck?

Collect `docker compose ps`, the last 200 lines of `docker compose logs backend` and `docker compose logs ml`, and what you did. Remove secrets before sharing logs.
