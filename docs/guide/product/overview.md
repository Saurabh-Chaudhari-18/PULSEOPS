# Overview

The first screen after you sign in. It answers one question: **how is every connected service doing right now, and which ones need me?**

## What it shows

### Summary tiles

| Tile | Meaning |
|---|---|
| **Services** | How many services sent data in the period, split by health: healthy, warning, critical, no data |
| **Requests** | All requests received by all services in the period, and the average per second |
| **Server errors** | The share of all requests answered with a server error (5xx) |
| **p95 latency** | 95% of all requests were faster than this; computed from every service's merged latency histogram, not averaged |
| **Database p95** | The same for database calls, with the database health |

### Needs attention

Services past a health threshold in this period, **worst first**: critical before warning, and services whose connection is in error. Each row says why in words, for example *p95 1,240 ms ≥ 1,000 ms* or *5xx rate 6.1% ≥ 5%*. Select a service to open it.

When nothing needs attention, the panel says so. That is the state you want to see.

### All services

Every active service with its health, throughput, server error rate, p95 latency and when it last sent data. Select a row to open the service.

## Controls

- **Time range**: 15 minutes to 7 days. Health and numbers are computed over the chosen period, so *1 hour* means "the last hour as a whole".
- **Project filter** (*All projects*): show one application's services and totals instead of the whole organization.

## How health is decided

| Health | When |
|---|---|
| Critical | 5xx rate ≥ 5%, or p95 ≥ 1,000 ms |
| Warning | 5xx rate ≥ 1%, or p95 ≥ 500 ms |
| Healthy | Below both, **or fewer than 20 requests in the period** |
| No data | No requests in the period |

The 20-request floor stops a single slow request on a quiet service from turning it red. Client errors (4xx) never affect health.

> [!TIP]
> Health is a fixed-threshold judgement over the chosen period. For "is this service behaving differently from usual?", look at [Anomalies](anomalies.md), which compare each service with its own baseline whatever its normal speed is.

## When the screen is empty

*Nothing to monitor yet* means no service in the organization has sent data. Create an application and connect a service: [Connect your first service](../get-started/first-service.md), or [load demo data](../get-started/demo-data.md).

## Related

- [Services](services.md): one service in detail
- [Metrics and formulas](../reference/metrics.md): exact definitions
- [API: monitoring overview](../reference/api-telemetry.md#monitoring-overview)
