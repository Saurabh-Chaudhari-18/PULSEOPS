# The ML service

Anomaly detection runs in a small, separate Python service. This page explains what it does, how it's secured and how to run it outside Docker.

## What it does

Every minute the backend's detection job:

1. finds every service that sent data in the last 15 minutes;
2. builds per-minute series for each one: request rate, p95 latency, server error rate, database p95, connection-pool use, plus request rate, latency and errors for its 10 busiest endpoints (up to 200 series per request, 180 minutes of history each);
3. sends them to the ML service's `POST /v1/detect`;
4. stores the findings it returns as [anomalies](../product/anomalies.md), correlates them into incidents and runs root-cause analysis.

The ML service compares the newest minutes of each series with that series' own baseline, using the median and the median absolute deviation, and returns explained findings: what changed, by how much, how sure, and why the rest was skipped. The full rules are in [Detection rules](../reference/detection-rules.md).

It is **stateless**: no database, no files, nothing remembered between calls. It never sees raw telemetry, only numeric series, and it can't reach other organizations' data even if compromised.

## Security

- `POST /v1/detect` requires the header `X-PulseOps-ML-Secret`, compared in constant time with `PULSEOPS_ML_SECRET` (at least 32 characters, the same value as the backend's). The service refuses to start without a secret.
- `GET /health` is open, for container health checks. It returns no data.
- Request bodies over 4 MiB, more than 200 series or more than 1,440 points per series are rejected.
- The API documentation pages FastAPI usually serves are turned off.
- In Docker, the service is reachable only inside the Compose network.

## Sensitivity

`PULSEOPS_ANOMALY_SENSITIVITY` on the **backend** chooses how far from normal a measurement must move:

| Sensitivity | Robust z-score needed | Use when |
|---|---|---|
| `high` | 3.0 | You'd rather see more and dismiss some |
| `medium` (default) | 3.5 | Most installations |
| `low` | 4.5 | Noisy services, or while a new service builds up a week of history |

Minimum practical changes (for example, latency must rise by at least 50 ms and to 1.5× usual) apply at every sensitivity, so very stable services don't produce tiny findings.

## Daily and weekly patterns

With each series the backend also sends the same metric around the same time yesterday and a week ago. A change that is usual for this time of day on both days is not reported, and is counted on the Anomalies screen instead. The ML service still keeps nothing: the earlier days come with each request. See [Detection rules](../reference/detection-rules.md#daily-and-weekly-patterns).

## Is it working?

**Respond → Anomalies** shows a line about detection at the top:

| Message | Meaning |
|---|---|
| *Detection runs every minute, last 20 seconds ago: 42 series checked, 3 not judged yet (insufficient history)* | All good. Series with less than 30 minutes of history are not judged yet. |
| *The last detection run failed: …. Detection needs the ML service to be running.* | The backend couldn't reach the ML service, or it refused the request. |
| *Anomaly detection is switched off on this server.* | `PULSEOPS_ANOMALY_DETECTION=false` |

From the command line:

```bash
docker compose ps ml                     # should say healthy
docker compose logs --tail 50 ml
docker compose exec ml python -c "import urllib.request;print(urllib.request.urlopen('http://127.0.0.1:8500/health').read())"
```

> [!IMPORTANT]
> While the ML service is down, **nothing is detected and incidents are not resolved automatically**. Telemetry, screens and threshold alerts keep working. There is no built-in alert on detection health yet, so check the Anomalies screen after maintenance.

## Run it without Docker

Python 3.11 or later:

**Windows PowerShell**

```powershell
cd ml-service
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
$env:PULSEOPS_ML_SECRET = "<the same 32+ character value as the backend>"
uvicorn --factory app.main:create_app --host 127.0.0.1 --port 8500
```

**Linux and macOS**

```bash
cd ml-service
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
export PULSEOPS_ML_SECRET="<the same value as the backend>"
uvicorn --factory app.main:create_app --host 127.0.0.1 --port 8500
```

Point the backend at it with `PULSEOPS_ML_URL=http://localhost:8500`. For tests, install `requirements-dev.txt` and run `python -m pytest`.

## Resources

The service is a single small Python process. Its Docker memory limit is 256 MB, and since it keeps nothing between calls, its memory use doesn't grow with the amount of telemetry you store. If you monitor many hundreds of services, watch its CPU during the detection run each minute.
