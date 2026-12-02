# Sizing and scaling

PulseOps is built to run well on modest hardware. This page helps you tell when it needs more, and which knob to turn.

## Starting points

| Installation | Machine | Notes |
|---|---|---|
| Trying it out, a few services | Laptop with 8 GB RAM | The Docker defaults (about 1.8 GB for the stack) |
| A team, tens of services | 4 cores, 8 GB, SSD | Raise the backend's memory limit to 2 GB and the database's to 1–2 GB |
| Many teams, hundreds of services | 8+ cores, 16–32 GB, fast SSD; or a managed PostgreSQL | Raise ingestion workers and the database pool; consider shorter raw retention |

No load test results are published yet; the JMeter plan in `performance/jmeter` is ready to measure your own hardware.

## Where the limits are

| Symptom | Bottleneck | What to change |
|---|---|---|
| Senders get `503 INGEST_BUSY` | Storage can't keep up with ingestion | `PULSEOPS_INGEST_WORKERS` (default 2) up to 4–8, and `PULSEOPS_DB_POOL_SIZE` above the worker count. Check the database's disk first. |
| Senders get `429 RATE_LIMITED` | A key sends more than 600 batches a minute | Batch more per request (the OpenTelemetry batch processor does this), or raise `PULSEOPS_INGEST_RATE_PER_KEY` |
| `413 Payload Too Large` | Exports over 1 MiB compressed | Enable gzip on the exporter; or raise `PULSEOPS_INGEST_MAX_BYTES` (4 MiB at most behind the web container) |
| Charts over 7 or 30 days are slow | Aggregation reads many minute rows | More database memory; or shorter ranges. Pre-computed rollups are planned. |
| Log search is slow | Text search scans the time range | Narrow the range and add a service or level filter. A full-text index is planned for large volumes. |
| The disk fills up | Raw telemetry | Shorter raw retention (the biggest tables are spans and logs); trace sampling |
| Detection takes most of the minute | Many services and endpoints | Give the ML container more CPU |

## Memory limits in Docker

The limits are in `deployment/docker-compose.yml` (`mem_limit`). Change them in an override file rather than editing it:

```yaml
# deployment/docker-compose.override.yml
services:
  backend:
    mem_limit: 2g
    environment:
      PULSEOPS_INGEST_WORKERS: "4"
      PULSEOPS_DB_POOL_SIZE: "20"
  postgres:
    mem_limit: 2g
    command: ["postgres", "-c", "shared_buffers=512MB", "-c", "max_connections=100"]
```

The backend's Java heap is 70% of its container limit, so it follows automatically. For PostgreSQL, `shared_buffers` around a quarter of its memory is a good rule.

## Reducing volume at the source

The cheapest scaling is sending less:

- **Trace sampling.** Keeping 25% of traces cuts span and log storage by about three quarters. Request rates and error rates then come from the sample.
- **Drop noise.** Health checks and static file requests rarely matter. Filter them in the [Collector](../send-data/collector.md) or with your SDK's sampler.
- **Shorter raw retention.** Aggregated API metrics (30 days) cover most questions; raw spans and logs are mostly needed for recent incidents.

## Running several backend instances

Several backend instances can share one database behind a load balancer:

- Background jobs (detection, alerts, retention, token cleanup) take a lease in the database, so each runs on one instance at a time.
- Sign-in is stateless (tokens), so any instance can serve any request.

Two things are still per instance:

- **Rate limits** are counted in memory, so with N instances a client can reach up to N times the configured limit.
- **The ingestion queue** is in memory per instance. A crash loses only that instance's queued batches.

> [!NOTE]
> For a hosted multi-tenant service, plan a shared rate limiter and a durable ingestion queue. Both are known limitations of version 1; see [Known limitations](../reference/known-limitations.md).

## Using a managed PostgreSQL

Point `PULSEOPS_DB_URL` at it and create the `pulseops_app` role as **not** a superuser and **without** `BYPASSRLS`; row-level security depends on it. PostgreSQL 16 is the tested version. The first-start script in `deployment/postgres/init` shows exactly what the database needs.
