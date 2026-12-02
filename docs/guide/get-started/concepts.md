# Core concepts

The words PulseOps uses on every screen, what each one means, and how they fit together.

```text
Organization ─┬─ Members (owner, admin, member, viewer)
              ├─ Applications ─┬─ Services ──── telemetry: traces, logs, metrics, database calls, events
              │                └─ Integration keys
              ├─ Anomalies ──► Incidents ──► Root-cause hypotheses
              ├─ Alert rules ──► Notification channels
              └─ Settings: data retention, audit log
```

## Organization

The top-level workspace. Everything (applications, telemetry, incidents, alerts, settings) belongs to exactly one organization, and nothing is shared between organizations. One account can belong to several organizations and switch between them with the organization menu at the top of the app.

Organizations are completely separated from each other: every request checks that you are a member, and the database itself refuses to return another organization's rows (PostgreSQL row-level security). If you ask for something in an organization you do not belong to, PulseOps answers *not found* rather than *forbidden*, so it does not even reveal that it exists.

## Member and role

A **member** is an account that belongs to an organization, with one **role**:

| Role | Can |
|---|---|
| **Owner** | Everything, including renaming or deleting the organization and changing data retention |
| **Admin** | Everything except organization settings: applications, services, keys, members, incidents, alert rules |
| **Member** | See everything and work on incidents (acknowledge, assign, comment, resolve) and anomalies |
| **Viewer** | See everything, change nothing |

Every organization always has at least one owner. Full details: [Team and roles](../admin/team-and-roles.md) and the [permission reference](../reference/permissions.md).

## Application (project)

A group of services that make up one product or system, such as *Shop* or *Mobile API*. The sidebar calls them **Applications**; the API and the projects screen call them **projects**. An application has an environment (production, staging, testing, development, other), an optional technology summary, region and description.

Applications matter beyond tidiness: automatic incidents group anomalies **per application**, and integration keys belong to an application.

An application can be **archived** (kept, but it accepts no new services, keys or data) and restored, or **deleted** (its services are deleted and all its keys revoked at once).

## Service

One running program that sends its own telemetry: `order-service`, `payment-service`, `mobile-bff`. PulseOps shows performance, database calls, logs and deployments per service.

A service's **connection status** tells you honestly whether data is flowing:

| Status | Meaning |
|---|---|
| **Not connected** | No method chosen yet and no data received |
| **Waiting for data** | A method is chosen; nothing has arrived yet |
| **Connected** | Data has actually been received and processed |
| **Connection error** | An application with a valid key tried to send data but it was rejected before the service ever connected |
| **Disabled** | Ingestion turned off, or the service archived or deleted |

A service that is connected but has sent nothing for 15 minutes is shown as not receiving data right now.

## Integration key

The secret an application uses to send data. Keys start with `po_`, are shown once when created and stored only as a hash. A key either works for **one service** (everything it sends goes to that service) or for **any service in its application** (each batch says which service it is for). Keys can expire, be revoked at once, or be rotated with a grace period. See [Integration keys](../admin/integration-keys.md).

Keys can only send data. They cannot read anything or call the management API.

## Signals

What your services send, and what PulseOps derives from it:

| Signal | What it is | Where you see it |
|---|---|---|
| **Traces and spans** | One trace follows one request through every service it touches; each step is a span with a start, a duration and attributes | [Traces](../product/traces.md), [Dependency map](../product/dependency-map.md) |
| **Request metrics** | Derived from incoming HTTP spans (or REST performance events): count, errors and latency per endpoint and minute | [Overview](../product/overview.md), [API monitoring](../product/api-monitoring.md) |
| **Database calls** | Derived from database spans: the statement's shape (values replaced by `?`), duration, errors | [Database monitoring](../product/database-monitoring.md) |
| **Logs** | Log lines with level, message and, when available, the trace they belong to | [Logs](../product/logs.md) |
| **Metrics** | OpenTelemetry metrics, kept as one-minute summaries: JVM CPU, heap, threads, connection pool and anything else you export | Service runtime charts, connection pool |
| **Events** | REST events: performance, errors, metrics, business and custom events | Request metrics, logs |
| **Deployments** | A version of a service going live: detected from telemetry, announced or recorded | [Deployments](../product/deployments.md) |

## Endpoint and route template

An **endpoint** is an HTTP method plus a **route template**, such as `GET /orders/{id}`. PulseOps groups requests by template, not by raw URL, so `/orders/1` and `/orders/2` count as the same endpoint. OpenTelemetry provides the template (`http.route`); otherwise path segments that look like identifiers (numbers, UUIDs, long hex strings, long mixes of letters and digits) are replaced by `{id}` automatically, and query strings are dropped.

## Health

Each service gets a health status for the chosen period, from its server errors and p95 latency:

| Health | When |
|---|---|
| **Critical** | 5% or more of requests failed with a server error (5xx), or p95 latency is 1,000 ms or more |
| **Warning** | 1% or more server errors, or p95 latency 500 ms or more |
| **Healthy** | Below both thresholds, **or fewer than 20 requests** (too few to judge) |
| **No data** | No requests in the period |

Health always comes with a reason in words, never colour alone. Databases have their own thresholds (see [Metrics and formulas](../reference/metrics.md)).

## Percentiles

**p50**, **p95** and **p99** latency are the times under which 50%, 95% and 99% of requests finished. p95 is the main latency number in PulseOps: it shows what the slowest one-in-twenty users experience, which an average hides. Percentiles are computed from merged latency histograms, never averaged across minutes.

## Error rate

The share of requests answered with a **server error (5xx)**. Client errors (4xx, such as *not found* or *unauthorised*) are counted separately as client errors, because they usually mean a caller did something wrong, not that the service is broken.

## Time range

Every monitoring screen shows one period: the last **15 minutes**, **1 hour** (the default), **6 hours**, **24 hours** or **7 days**. The range is part of the page address, so a link you share shows the same period. Live ranges refresh automatically.

## Anomaly

A measurement that moved far away from **its own** recent baseline and stayed there for several minutes: for example *p95 latency 2,475 ms is far above its usual 286 ms*. PulseOps checks five measures per service every minute: request rate, p95 latency, server error rate, database p95 and connection-pool use. See [Anomalies](../product/anomalies.md).

## Incident

A problem to work on. PulseOps opens one automatically when anomalies in one application are serious (one high or critical anomaly, or two or more together), keeps adding related anomalies to it, and resolves it automatically when they all recover, unless someone is working on it. People can also report incidents by hand. Incidents move through **open → investigating / acknowledged → resolved → closed**. See [Incidents](../product/incidents.md).

## Hypothesis

A possible root cause of an incident, such as *Slow database queries* or *Deployment of version 2.5.0*, with a **confidence** between 0 and 0.9 (*likely*, *possible* or *weak*), the observations that support it, the ones that argue against it, and steps to confirm it. PulseOps never claims a cause is confirmed. See [Root cause analysis](../product/root-cause-analysis.md).

## Alert rule and channel

An **alert rule** watches a measure (for example *server error rate above 5% over 5 minutes* for one service) or watches for new incidents, and **fires** when its condition is met. It notifies one or more **channels** (an email address, a Slack incoming webhook or any HTTPS webhook) when it fires and, if you want, when it recovers. See [Alerts](../product/alerts.md).

## Retention

How long each kind of data is kept before the hourly cleanup deletes it. Raw data (logs, traces, database calls, events) defaults to 7 days, per-minute metrics to 30 days, and resolved anomalies and alert history to 365 days. Incidents are never deleted by retention. See [Data retention](../admin/data-retention.md).
