# Traces

A trace follows one request through every service it touched: which services were involved, in what order, how long each step took and where it failed.

## Concepts in one minute

```text
POST /api/checkout                      web-gateway        ████████████████████████  1,580 ms
  POST                                  web-gateway         ██████████████████████    1,570 ms
    POST /orders                        order-service        █████████████████████    1,560 ms
      INSERT shop.orders                order-service        ▏                            6 ms
      POST                              order-service         ████████████████████    1,540 ms
        POST /payments                  payment-service       ███████████████████     1,535 ms
          SELECT shop.payments          payment-service       ██████████████████      1,512 ms  ← here
          POST                          payment-service                          █       18 ms (Stripe)
```

- A **span** is one step: an incoming request (*server*), an outgoing call (*client*), a database call, a message sent (*producer*) or received (*consumer*), or internal work.
- Spans have a parent, which makes the tree. A span's bar starts when it started and is as long as it took.
- The **trace ID** (32 hex characters) is the same in every service the request passed through. OpenTelemetry passes it along in the `traceparent` HTTP header and message headers automatically.

## Finding traces

**Observe → Traces** lists traces with a span in the chosen period:

| Column | Meaning |
|---|---|
| **Started** | When the first span began |
| **Operation** | The entry operation, such as `POST /api/checkout` (the first incoming request, which is clearer than a client span named just `POST`) |
| **Service** | Where the trace started |
| **Duration** | From the first span's start to the last span's end |
| Failed spans | A red *N failed* label when any span ended in error |

Filters:

- **Service**: traces that touched the service.
- **Operation**: text in the root or entry operation.
- **Min ms**: only traces at least this long.
- **Failed only**: traces with at least one failed span.
- **Order**: *Newest first* (paged with **Load more**) or *Slowest first*.

## Reading a trace

Select a trace to open it. The header shows the entry operation, when it started, its duration, the number of spans and the services involved, and the trace ID.

**Timeline.** One row per span, indented by depth, with a bar on a shared time axis and the duration on the right. Each service has its own colour (legend at the top). Failed spans are outlined in red and marked *Error*.

**Select a span** to expand it: its service, kind, exact start offset and duration, status and status message, and all its **attributes**: for example `http.route`, `http.response.status_code`, `db.query.text` (already reduced to its shape), `url.full`, `server.address`, messaging destination, and exception details.

**Logs written during this trace**, below the timeline, lists every log line that carries this trace ID, from every service.

### Notices you may see

| Notice | Meaning |
|---|---|
| *The root span of this trace has not been received* | The first service is not sending data to PulseOps (or not yet), so the trace starts at its earliest known span |
| *…its parent span was not received* on a span | Its caller is outside PulseOps (a browser, an uninstrumented service, another organization's service) |
| *Only the first 2,000 spans are shown* | Very large traces are cut at 2,000 spans |

## How to read a slow trace

1. Look for the **longest bar that has no long child**: that span is where the time went, not just where it was waited for.
2. A long **database** span: open it and read the statement; then check [Database monitoring](database-monitoring.md) for that statement.
3. A long **client** span whose child (in the other service) is short: the time was lost **between** the services: network, a queue in front of the server, or connection pooling.
4. **Gaps** between children with no span: work inside the service that is not instrumented (CPU, locks, garbage collection).
5. Many short, identical database spans in a row: an N+1 query pattern.

## Where else traces appear

- [Database monitoring](database-monitoring.md): each slow or failed call links to its trace.
- [Logs](logs.md): each line with a trace ID links to it.
- [Incidents](incidents.md): the *Slowest traces* and *Failing traces* evidence for the incident's period.
- [Root cause analysis](root-cause-analysis.md): hypotheses reference example traces.

## Limits

- Spans are kept 7 days by default.
- Span events other than exceptions are not stored.
- A retried export does not duplicate spans (the same trace and span ID is stored once).
- Long periods with many traces can take a few seconds to search; narrow by service or operation.

## Related

- [Dependency map](dependency-map.md): the same calls, added up across all traces
- [API reference: traces](../reference/api-telemetry.md#traces)
