# Telemetry API

The data behind the Observe screens: monitoring figures, database statistics, logs, traces, the dependency map and deployments. Paths are relative to `/api/v1/organizations/{orgId}` and need a bearer token with `telemetry.read` (every role has it), unless noted.

Time ranges, steps and paging follow the rules in [API overview](api-overview.md#time-ranges). In short: `from` and `to` default to the last hour, latencies are in milliseconds, rates are fractions from 0 to 1, and missing data is `null`, never 0.

## Monitoring overview

`GET /monitoring/overview?from&to&projectId`

Organization totals (requests, requests per second, server error rate, p95), the number of services by health, `attention` (services that are *Critical*, *Warning* or failing to connect, worst first), `allServices`, and `database` totals.

## Service monitoring

| Endpoint | Returns |
|---|---|
| `GET /services/{id}/monitoring/summary?from&to` | Requests, requests per second, server and client errors, error rate, average, p50, p95, p99 and max latency, counts per status class, connection status, and `health` `{status, reasons}` |
| `GET /services/{id}/monitoring/timeseries?from&to&step[&method&route]` | Evenly spaced points: requests, requests per second, errors, error rate, average, p50, p95, p99. For one endpoint, pass `method` and `route` (the template). |
| `GET /services/{id}/monitoring/endpoints?from&to&sort&search&limit` | Every method and route template with the same statistics and `lastSeen`. `sort`: `requests` (default), `errors`, `error_rate`, `p95`, `p99`, `avg`, `route`. `search` filters routes. `limit` 1–200 (default 50). |
| `GET /services/{id}/monitoring/runtime?from&to&step` | `cpuUtilization` (0–1), `heapUsedBytes`, `heapLimitBytes`, `threads`, `loadedClasses`. `available: false` when the service sends none; `metricNames` lists what it does send. |

**Health** is `NO_DATA` (no requests), `HEALTHY`, `WARNING` (server error rate 1% or more, or p95 500 ms or more) or `CRITICAL` (5% or more, or 1,000 ms or more). With fewer than 20 requests a service is `HEALTHY`: too little traffic to judge.

Percentiles are computed from merged latency histograms, never by averaging percentiles. `errorRate` counts only 5xx; 4xx are reported as `clientErrors`.

Errors: `400 INVALID_TIME_RANGE`, `INVALID_SORT`, `METHOD_REQUIRED`, `INVALID_METHOD`.

## Database monitoring

Under `/services/{serviceId}/monitoring/database`. `slowMs` (1–600,000, default 500) sets what counts as a slow call. Durations are **exact** percentiles over individual calls.

| Endpoint | Returns |
|---|---|
| `GET /summary?from&to&slowMs` | Calls, calls per second, errors, error rate, slow calls, total time, average, p50, p95, p99, max; a breakdown by database system and operation type with share of time; `health` (`WARNING` at 1% errors or p95 200 ms; `CRITICAL` at 5% or 1,000 ms) |
| `GET /operations?from&to&sort&search&limit&slowMs` | Statement shapes (system, type, statement, table) with calls, errors, slow calls, total time, **share of database time**, average, p50, p95, p99, max, `lastSeen` and `slowestTraceId`. `sort`: `total_time` (default), `calls`, `avg`, `p95`, `p99`, `max`, `errors`, `error_rate`, `slow`. |
| `GET /timeseries?from&to&step&operation&slowMs` | Per step: calls, calls per second, errors, slow calls, average, p50, p95, p99. For all calls, or one statement. |
| `GET /calls?from&to&minDurationMs&errorsOnly&limit` | Individual calls, slowest first, with error message and trace and span IDs. By default calls of 500 ms or more; with `errorsOnly=true`, failed calls of any duration. |
| `GET /pool?from&to&step` | Connection-pool `used`, `idle`, `max`, `pending` and `peakUsed`, summed across pools. `available: false` when not reported. |

## Logs

| Endpoint | Returns |
|---|---|
| `GET /logs?from&to&serviceId&minLevel&levels&q&traceId&cursor&limit` | Log entries, newest first: service, time, level, message, logger, trace and span IDs, attributes |
| `GET /logs/histogram?from&to&step&…` | Per step: the total and the count per level, with the same filters |

- `minLevel`: `TRACE`, `DEBUG`, `INFO`, `WARN` (or `WARNING`), `ERROR`, `FATAL`. Or exact `levels` as a comma-separated list.
- `q`: text in the message, case-insensitive, up to 200 characters.
- `traceId`: 32 hexadecimal characters.
- `limit`: 1–500 (default 100). Use `nextCursor` for the next page.

Errors: `400 INVALID_LEVEL`, `INVALID_TRACE_ID`, `INVALID_CURSOR`, `QUERY_TOO_LONG`.

## Traces

| Endpoint | Returns |
|---|---|
| `GET /traces?from&to&serviceId&minDurationMs&errorsOnly&name&sort&cursor&limit` | Traces with a span in the window: start, duration, span and error counts, number of services, root operation and service, `entryName` (the first server span, such as `POST /api/orders`), `complete` (the root span arrived). `sort`: `recent` (paged with cursors) or `slowest`. `name` filters the root or entry operation. `limit` 1–200 (default 50). |
| `GET /traces/{traceId}` | Every span (up to 2,000) as a depth-first tree with `depth`, `offsetMs`, duration, status, attributes and `orphan` (the parent never arrived); the trace's logs (up to 500); services; totals; `complete`; `truncated` |

Errors: `400 INVALID_SORT`, `INVALID_DURATION`, `INVALID_TRACE_ID`; `404 TRACE_NOT_FOUND`, also for another organization's trace.

## Dependency map

`GET /dependencies?from&to&projectId&serviceId`, at most 7 days.

```json
{
  "from": "…", "to": "…",
  "nodes": [
    { "id": "service:…", "type": "SERVICE", "name": "order-service", "serviceId": "…", "projectId": "…", "detail": "Shop" },
    { "id": "database:postgresql/orders", "type": "DATABASE", "name": "orders", "detail": "postgresql" },
    { "id": "external:api.stripe.com", "type": "EXTERNAL", "name": "api.stripe.com" }
  ],
  "edges": [
    { "source": "service:…", "target": "database:postgresql/orders",
      "calls": 5210, "callsPerMinute": 86.8, "errors": 0, "errorRate": 0.0, "p95Ms": 14.2, "avgMs": 4.1 }
  ]
}
```

Node types: `SERVICE`, `DATABASE`, `EXTERNAL`, `MESSAGING`. Edges are measured on the calling side, busiest first. With `projectId`: calls of that project's services and calls into them. With `serviceId`: only that service's callers and callees. How edges are derived is in [OpenTelemetry mapping](../send-data/opentelemetry-mapping.md#calls-between-services).

Errors: `400 INVALID_RANGE` (over 7 days).

## Deployments

| Method and path | Permission | Notes |
|---|---|---|
| `GET /deployments?serviceId&projectId&from&to&limit` | `telemetry.read` | Newest first; default the last 30 days, at most 400. `limit` 1–500 (default 100). |
| `POST /services/{serviceId}/deployments` | `project.manage` | Record one by hand. Body as the [announcement](ingestion-api.md#deployment-announcements), without `service`. `201`. |
| `DELETE /deployments/{deploymentId}` | `project.manage` | `204`. A detected version that is still running is recorded again within minutes. |

```json
{ "id": "…", "serviceId": "…", "serviceName": "payment-service", "projectId": "…",
  "version": "2.5.1", "previousVersion": "2.5.0", "environment": "production",
  "source": "api", "description": "Fix slow card lookup", "commitSha": "a1b2c3d4",
  "deployedAt": "…", "lastSeenAt": "…", "createdAt": "…" }
```

`source` is `detected` (from `service.version`), `api` (announced by a pipeline) or `manual` (recorded by a person).
