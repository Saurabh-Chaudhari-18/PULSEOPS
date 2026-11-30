# PulseOps load test (JMeter)

`pulseops-api.jmx` runs three thread groups at the same time for `duration` seconds:

| Group | What it does |
|---|---|
| Telemetry ingestion | `POST /api/v1/ingest/v1/events`, 10 performance events per batch (1 in 10 is a 500), 200 ms between batches per thread; expects 202 |
| Dashboard and incident APIs | Overview, service summary / time series / endpoints, database summary, incidents, anomalies, logs and traces; 500 ms think time; expects 200 |
| Authentication | `POST /api/v1/auth/login` at `authPerMinute` (default 1/min: the login limit is 10 per 5 minutes per email) |

Nothing here contains results. Record numbers only from a real run, with the machine and settings next to them (see the template below).

## Before you run

1. Start PostgreSQL, the backend and (optionally) the ML service as usual. Run `scripts/dev-bootstrap.ps1` once to get an organization, a service and an integration key.
2. **Raise the per-user and per-key limits for the test**, otherwise the result measures the rate limiter, not the system. Start the backend with:
   ```
   PULSEOPS_API_RATE_PER_USER=1000000
   PULSEOPS_INGEST_RATE_PER_KEY=1000000
   ```
3. Get an access token (valid 15 minutes, so keep `duration` ≤ 840 s or refresh it). PowerShell:
   ```powershell
   $t = (Invoke-RestMethod -Method Post http://localhost:18080/api/v1/auth/login -ContentType application/json `
         -Body '{"email":"demo@example.com","password":"pulseops-local-demo-only"}').accessToken
   ```
4. Look up `orgId` and `serviceId` (both in the address bar of the service page in the web app).

### Against the Docker stack (recommended: production-like, with memory limits)

In `deployment/.env` set `PULSEOPS_API_RATE_PER_USER=1000000` and `PULSEOPS_INGEST_RATE_PER_KEY=1000000`, run `docker compose up -d`, then use `http://localhost:8088` instead of `18080` above and `-Jport=8088` below (requests then also pass through nginx). Watch resources with `docker stats`. Set both limits back to `600` afterwards.

## Run (non-GUI, Apache JMeter 5.6)

```
jmeter -n -t performance/jmeter/pulseops-api.jmx -l results.jtl -e -o report ^
  -Jprotocol=http -Jhost=localhost -Jport=18080 ^
  -JorgId=<org-id> -JserviceId=<service-id> -Jservice=order-service ^
  -Jtoken=<access-token> -JingestKey=<po_...> -Jpassword=pulseops-local-demo-only ^
  -JapiThreads=4 -JingestThreads=4 -Jduration=300
```

`report/index.html` then shows requests per second, average, p90/p95/p99 and error rate per request. Watch CPU and memory of the backend and PostgreSQL during the run (Task Manager or `docker stats`) and the database with `SELECT * FROM pg_stat_activity` / `pg_stat_statements` if enabled.

On an 8 GB development machine keep thread counts small (4 + 4); the backend, PostgreSQL, the ML service, the sample application and JMeter all share it.

## Recording results

Copy this into `docs/PERFORMANCE.md` for each run:

```
Date / commit:
Machine (CPU, RAM, OS) and what else was running:
Settings (threads, duration, limits raised):
Per request: samples, req/s, avg ms, p95 ms, p99 ms, error %:
Backend CPU / memory (peak):
PostgreSQL CPU / memory (peak):
Notes:
```
