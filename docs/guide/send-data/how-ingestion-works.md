# How ingestion works

This page follows one piece of telemetry from your application to the screen, so you know what PulseOps checks, what it keeps, and what you can expect when something goes wrong.

## The three ways in

| Way in | Endpoint | Body | Best for |
|---|---|---|---|
| **OpenTelemetry (OTLP/HTTP)** | `POST /otlp/v1/traces`, `/otlp/v1/logs`, `/otlp/v1/metrics` | Binary protobuf, optionally gzip | The Java agent, any OpenTelemetry SDK, the OpenTelemetry Collector |
| **REST events** | `POST /api/v1/ingest/v1/events` | JSON, up to 500 events | Scripts, batch jobs, languages without OpenTelemetry |
| **Deployment announcements** | `POST /api/v1/ingest/v1/deployments` | JSON, one deployment | CI/CD pipelines |

All three use the same **integration key** and the same address. With the Docker install that address is the one you open in the browser, for example `http://localhost:8088`; the web container passes `/otlp` and `/api` on to the backend.

> [!TIP]
> The connection guide on each service's **Connection** tab shows the exact address and settings for your installation. When in doubt, copy from there.

## What happens to a request

```text
your app ──► key check ──► size and rate limits ──► validation ──► queue ──► workers ──► database
              401/403          413 / 429               400            503          (async)
```

1. **The key is checked.** The `X-PulseOps-Key` header (or `Authorization: Bearer po_…`) must hold a key that exists, is not revoked and has not expired. Only a hash of each key is stored, so the check compares hashes. The key decides the organization and application the data belongs to.
2. **The service is worked out.** A **service-scoped** key sends everything to its own service, whatever the payload says. A **project-wide** key needs the payload to name the service (`service` in REST, `service.name` in OpenTelemetry), and that service must already exist in the application. PulseOps never creates services on its own, so a typo can't fill your application with junk services.
3. **Limits are applied.** The body may be at most 1 MiB (compressed size for OTLP; up to 16 MiB once unzipped). Each key may send 600 batches a minute. Over either limit the request is refused with `413` or `429`.
4. **The content is validated.** REST batches are all-or-nothing: one bad event rejects the batch with the exact field (`events[3].timestamp`). OpenTelemetry exports are more forgiving: items that can't be used (a zero span ID, a timestamp eight days old) are dropped and counted in the response's `partial_success`, and the rest is kept.
5. **Secrets are removed.** Before anything is queued, attributes whose names look secret are replaced with `[REDACTED]`, and tokens, keys, passwords in URLs and card numbers are scrubbed from free text. See [Data privacy](privacy.md).
6. **The batch is queued.** PulseOps answers at once (`202` for REST, `200` for OTLP). If the queue is full it answers `503 INGEST_BUSY` with `Retry-After`, and well-behaved clients wait and try again.
7. **Workers store it.** A small pool of workers writes each batch in one database transaction, inside your organization's row-level security boundary. The service's connection status is updated at the same moment, so **Connected** always means data was really stored.

Data usually appears on screen within a few seconds. OpenTelemetry SDKs export in batches, typically every 5 seconds for traces and every 60 seconds for metrics, so allow up to a minute for the first metric chart.

## What is derived from what

PulseOps doesn't ask you to send "API metrics" or "database metrics" separately. It derives them from standard telemetry:

| You send | PulseOps derives |
|---|---|
| A **server span** with an HTTP method | One API request: method, route, status code and duration. Feeds [API monitoring](../product/api-monitoring.md), [Services](../product/services.md) and detection. |
| A **span with `db.system`** | One database operation: system, operation, table and the statement's shape with every value removed. Feeds [Database monitoring](../product/database-monitoring.md). |
| An **`exception` span event** | An ERROR log line linked to the trace. |
| **Client and producer spans** | Edges between services, and to external systems, on the [Dependency map](../product/dependency-map.md). |
| **`service.version`** on the resource | A [deployment](../product/deployments.md) the first time a version is seen. |
| **Log records** | [Logs](../product/logs.md), linked to traces by their trace ID. |
| **Metrics** | One row per metric, attribute set and minute (count, sum, min, max, last). JVM and connection-pool metrics feed the service's runtime charts. |
| REST **performance** events | API requests, exactly like server spans. |
| REST **error** events | An error count and an ERROR log line. |
| REST **metric**, **business** and **custom** events | Stored and kept for the raw retention period. No screen shows them yet; see [Known limitations](../reference/known-limitations.md). |

Routes are kept **low-cardinality**. If the span has `http.route` (frameworks and the Java agent set it), that template is used as is. Otherwise PulseOps builds one from the path: segments that are numbers, UUIDs, long hex strings or long letter-and-digit tokens become `{id}`, so `/orders/12345` and `/orders/67890` are counted together as `/orders/{id}`. Query strings are dropped.

## Delivery guarantees

- **At most once.** Batches waiting in the queue when the server is killed abruptly are lost. A normal shutdown drains the queue for up to 20 seconds first. This is a deliberate trade-off for a single small server with no message broker; see [Known limitations](../reference/known-limitations.md).
- **Retries are safe for spans.** A span that arrives twice (same trace and span ID) is stored once, so an exporter retrying after a timeout doesn't double-count requests.
- **REST events are not de-duplicated.** If your script retries a batch that was in fact accepted, the events are stored twice. Retry only on `429`, `503` and network errors, never on `202`.

## Time limits

| Data | Accepted when its timestamp is |
|---|---|
| Spans, logs, REST events | No older than 7 days and no more than 5 minutes in the future |
| Deployment announcements | Within the last 30 days, not in the future |

A server with a badly wrong clock is the most common reason for "accepted but not shown". Check the response's `partial_success` message, or the time on the sending machine.

## Next steps

- [Java and Spring Boot](java.md): the quickest way in for JVM services.
- [OpenTelemetry SDKs](opentelemetry-sdks.md): Node.js, Python, Go, .NET and others.
- [Ingestion API reference](../reference/ingestion-api.md): every field and error code.
