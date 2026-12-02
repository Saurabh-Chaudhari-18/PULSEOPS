# Dependency map

What each service calls (other services, databases, message queues and systems outside PulseOps), drawn from your traces, with traffic, failures and latency on every connection.

## What it answers

- *What does `order-service` depend on?* Follow its arrows.
- *Who calls `payment-service`?* Look at the arrows into it.
- *Which connection is failing or slow right now?* Failing connections are red; every connection's numbers are one hover away.
- *Does anything call that old service any more?* If no arrow reaches it in the last 7 days, nothing instrumented does.

## Reading the map

**Observe → Dependency map** lays the map out from left to right:

```text
 callers            their callees                      databases, queues, outside systems
 ┌───────────┐     ┌───────────────┐     ┌──────────────────┐     ┌────────────────────┐
 │web-gateway│ ──► │ order-service │ ──► │ payment-service  │ ──► │ postgresql / shop  │
 └───────────┘     └───────────────┘     └──────────────────┘ ─┐  └────────────────────┘
                          │                                    └► ┆ api.stripe.com    ┆ (dashed: outside)
                          └──────────────────────────────────────► │ order-events      │ (queue)
```

| Element | Meaning |
|---|---|
| **Box** | A service, a database (`system / database name`), a message queue (its topic or queue), or a system **outside PulseOps** (dashed border): a host or named peer your services call that sends no data itself |
| **Box colour** | A service's health in the period, with the status in words on the box |
| **Arrow** | Calls from one to the other. Thicker means more calls per minute |
| **Red arrow** | Failing: at least 5% of at least 5 calls failed |
| **Hover on an arrow** | Calls per minute, share failed and p95 latency, for example *order-service → payment-service: 14/min, 22.0% failed, p95 3.0 s* |
| **Select a service box** | Opens the service |

Services that nobody calls are in the left column; each service sits one column to the right of its deepest caller; databases, queues and outside systems are in the last column.

## Filters

- **Time range**: up to the last 7 days.
- **Service**: only that service's callers and the things it calls, which is the quickest way to read a large map.
- **Show table / Show map**: the table lists every connection (*From*, *To*, *Kind*, *Calls*, *Rate*, *Failed*, *p95*, *Average*), busiest first, with failing ones marked. Use it for exact numbers or with a screen reader.

Without a filter, every live service appears, including those without calls.

## How connections are found

PulseOps adds up the spans of the period, measured on the **calling** side:

| Connection | Recognised from |
|---|---|
| Service → service | A client or producer span whose child server or consumer span belongs to another service |
| Service → database | A client span with a database system; named by `db.namespace` (or `db.name`) |
| Service → queue | A producer or consumer span; named by its messaging destination |
| Service → outside system | Any other client span; named by `peer.service`, then `server.address`, then the URL's host (credentials and query removed), then the span name |

Because both ends of a service-to-service call must send traces, a call into a service that is not instrumented appears as a call to an **outside system** named after its host.

## Tips

- **Set `peer.service`** on outgoing calls to third parties (most OpenTelemetry instrumentations let you map hosts to names) so the map says *stripe-api* rather than an IP address.
- Calls across applications appear too: the map is organization-wide.
- Database boxes are named after the database, not the server, so two services using the same database share one box.

## Related

- [Traces](traces.md): the individual requests behind each arrow
- [Root cause analysis](root-cause-analysis.md): *Slow downstream dependency* and *Failing downstream dependency* use the same calls
- [API reference: dependency map](../reference/api-telemetry.md#dependency-map)
