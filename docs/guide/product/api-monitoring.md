# API monitoring

Latency, throughput and errors of one service and each of its endpoints, with a service picker so you can move between services quickly.

**Observe → API monitoring** shows the same content as a service's **Performance** tab (see [Services](services.md#performance)), with a **service selector** at the top. The chosen service is kept in the page address, so a link opens the same service and period.

## What you see

- **Tiles**: health with reasons, throughput, server error rate, p95 latency.
- **Charts**: latency (p50, p95, p99), throughput, server error rate, with deployment markers.
- **Endpoints**: every method and route template with requests, server errors, error rate, p50/p95/p99 and last call. Filter and sort; select one to focus the charts on it.
- **Runtime** (JVM services that export it): CPU, heap and threads.

## How the numbers are made

| Number | How |
|---|---|
| Requests | Incoming HTTP requests: OpenTelemetry **server** spans that have an HTTP method, and REST `performance` events with a status code |
| Throughput | Requests divided by the length of the period, in requests per second |
| Server errors, error rate | Requests answered 500–599, and their share of all requests |
| Client errors | Requests answered 400–499, shown separately; they never count as errors |
| p50 / p95 / p99 | From one-minute latency histograms merged across the period; never averaged across minutes |
| Endpoint | Method plus route template (`http.route`, or the path with identifiers replaced by `{id}`) |

Each minute of each endpoint is stored as one row with its count, errors and a latency histogram, which keeps the screen fast over long periods and keeps memory low.

> [!NOTE]
> For a period that ends now, the newest minute can read slightly low: agents export every few seconds, so the last seconds' requests may not have arrived yet.

## Common questions

**Why is an endpoint missing?** Only requests the service *receives* are endpoints. Calls it makes to other services or outside APIs are on the [Dependency map](dependency-map.md) and in [Traces](traces.md).

**Why do I see `/orders/{id}` and not my real URLs?** Grouping by template keeps one row per endpoint instead of one per order. Your framework provides the template through OpenTelemetry; without it, identifiers in the path are replaced automatically.

**Why is health *Healthy* with one slow request?** Fewer than 20 requests in the period are too few to judge.

## Related

- [Investigate a slow endpoint](../workflows/investigate-a-slow-endpoint.md)
- [Metrics and formulas](../reference/metrics.md)
