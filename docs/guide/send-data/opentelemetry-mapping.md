# OpenTelemetry mapping

This page lists every OpenTelemetry field PulseOps reads and what it does with it. PulseOps follows the [semantic conventions](https://opentelemetry.io/docs/specs/semconv/) and accepts both the current attribute names and the older ones still sent by many agents. Where two names are listed, the first one found wins.

Everything else you send is kept as an attribute of the span, log or metric (up to 64 per item) and shown in the trace and log details, but doesn't drive a screen.

## Resource attributes

Resource attributes describe the process that sent the data. They apply to everything in the export.

| Attribute | Used for |
|---|---|
| `service.name` | Which PulseOps service the data belongs to, with a **project-wide** key. Must match an existing service of the application; case doesn't matter. Ignored with a service-scoped key. |
| `service.version` | [Deployment](../product/deployments.md) detection. Up to 128 characters. |
| `deployment.environment.name`, `deployment.environment` | The environment shown on a detected deployment |
| `vcs.ref.head.revision` | The commit shown on a detected deployment |
| `telemetry.distro.name`, `telemetry.sdk.language`, `telemetry.auto.version` | Labelling the connection as **Java agent** or **OpenTelemetry (OTLP)** |
| `process.command_line`, `process.command_args`, `process.command` | **Dropped** on arrival. Command lines often hold passwords. |

## Spans

| Field | Used for |
|---|---|
| Trace ID, span ID, parent span ID | Building [traces](../product/traces.md). IDs must be 16 and 8 bytes and not all zeros. |
| Kind (`SERVER`, `CLIENT`, `PRODUCER`, `CONSUMER`, `INTERNAL`) | Deciding whether a span is a handled request, an outgoing call or internal work |
| Name, start and end time | The trace waterfall; duration |
| Status (`ERROR` + message) | Errors in traces and failed database calls |
| Events named `exception` | ERROR [log lines](../product/logs.md) linked to the trace. Other span events are not stored. |

### HTTP requests

A **server** span with an HTTP method becomes one API request in [API monitoring](../product/api-monitoring.md).

| Attribute | Used for |
|---|---|
| `http.request.method`, `http.method` | The method. Required: a server span without one is a trace only. |
| `http.route` | The route template, used as is |
| `url.path`, `http.target` | The path, templated if there is no `http.route` (`/orders/42` → `/orders/{id}`) |
| `http.response.status_code`, `http.status_code` | The status code. 5xx counts as an error. |

### Database calls

Any span with a database system becomes one [database operation](../product/database-monitoring.md).

| Attribute | Used for |
|---|---|
| `db.system.name`, `db.system` | The database type (`postgresql`, `mysql`, `redis`, …). Required. |
| `db.query.text`, `db.statement` | The statement, reduced to its shape: every literal value becomes `?`, at most 500 characters |
| `db.operation.name`, `db.operation` | The operation (`SELECT`, `INSERT`, `GET`, …). Also the statement when no text is sent, as for many NoSQL clients. |
| `db.collection.name`, `db.sql.table` | The table or collection |
| `db.namespace`, `db.name` | The database name on the [Dependency map](../product/dependency-map.md) |

### Calls between services

[Dependency map](../product/dependency-map.md) edges come from **client** and **producer** spans:

- When the child of a client span is a **server** or **consumer** span of another monitored service, the two services are connected.
- Otherwise the call goes to an external system, named by the first of: `peer.service`; for producers, `messaging.destination.name` or `messaging.destination`; `server.address`; `net.peer.name`; the host of `url.full` or `http.url` (credentials removed); and finally the span name.

> [!TIP]
> Set `peer.service` on calls to third parties (`payments-gateway`, `sms-provider`). It gives the map a readable name and keeps several hosts of the same provider together.

## Logs

| Field | Used for |
|---|---|
| Severity number | The level: 1–4 TRACE, 5–8 DEBUG, 9–12 INFO, 13–16 WARN, 17–20 ERROR, 21–24 FATAL |
| Severity text | The level when the number is missing (`WARNING` → WARN, `CRITICAL` and `PANIC` → FATAL); INFO when both are missing |
| Body | The message, secrets scrubbed, at most 8,000 characters |
| Instrumentation scope name | The logger name |
| Trace ID, span ID | The link from a log line to its trace |
| Time (or observed time) | When it happened |

## Metrics

Every metric is stored as one row per metric name, attribute set and minute, with count, sum, min, max and last value. Gauges and sums keep their values; histograms and summaries keep count, sum, min and max. Up to 2,000 series per request are accepted.

A few metrics drive specific charts:

| Metric | Shown as |
|---|---|
| `jvm.cpu.recent_utilization` | Service runtime: CPU |
| `jvm.memory.used`, `jvm.memory.limit` (where `jvm.memory.type` = `heap`) | Service runtime: heap used and limit |
| `jvm.thread.count` | Service runtime: threads |
| `jvm.class.count` | Service runtime: loaded classes |
| `db.client.connection.count` (by `db.client.connection.state`), `db.client.connection.max`, `db.client.connection.pending_requests` | Connection pool: used, idle, max, pending. Also feeds pool-saturation detection. |
| `db.client.connections.usage` (by `state`), `db.client.connections.max`, `db.client.connections.pending_requests` | The same, under the older names |

The pool is named by `db.client.connection.pool.name` or `pool.name`. The runtime charts understand the OpenTelemetry Java agent 2.x names; other runtimes' metrics are stored but don't fill those charts yet.

## What is changed on arrival

| Change | Why |
|---|---|
| Attributes with secret-looking names → `[REDACTED]` | Passwords and tokens must never be stored. See [Data privacy](privacy.md). |
| Tokens, keys, URL passwords and card numbers scrubbed from text | The same, for free text |
| SQL reduced to its shape | Query values can be personal data |
| Attribute keys cut to 128 characters, string values to 1,000 (stack traces 16,000) | Storage and screen limits |
| More than 64 attributes per item: the rest dropped | Storage limits |

## Not supported

- **OTLP over gRPC and OTLP/JSON.** Only HTTP with binary protobuf. Use a [Collector](collector.md) to convert.
- **Histogram buckets and exemplars.** Only count, sum, min and max are kept.
- **Per-instance metrics.** Two instances reporting the same gauge are averaged together.
- **Span links and non-exception span events.**
