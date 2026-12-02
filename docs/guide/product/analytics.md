# Analytics

Trends across the whole organization: how much traffic you serve, how reliable each service is, and how well your team handles incidents. Where the other screens answer *what is happening now*, Analytics answers *how are we doing*.

**Insights → Analytics** uses the same time range buttons as everywhere else; use **7 days** for weekly reviews.

## Incident handling

| Tile | Meaning |
|---|---|
| **Incidents opened** | Incidents detected in the period, how many were automatic, and by severity |
| **Active now** | Incidents not yet resolved |
| **Time to acknowledge** | From detection to acknowledgement: average and median, with how many incidents it is based on |
| **Time to resolve** | From detection to resolution: average and median |

The **Incidents** chart shows incidents opened and resolved per day (or hour).

> [!TIP]
> The **median** is the better everyday number: one incident left open over a weekend pulls the average up a lot and the median hardly at all. Track both over months.

## Traffic

Organization-wide charts of **Requests**, **Server error rate** and **p95 latency** across every active service. p95 is computed from all services' merged latency histograms, so a large slow service and a small fast one are weighed correctly.

## Where problems come from

| Panel | What it tells you |
|---|---|
| **Most common causes** | The leading root-cause hypothesis of each incident, counted. If *Slow database queries* tops the list every month, invest there |
| **Services most involved** | Incidents per service, counting linked anomalies. Your least stable services |
| **Anomalies by measure** | How many anomalies of each kind (latency, errors, traffic, database, pool), and how many were serious (high or critical) |
| **Alert rules that fired most** | With their average firing time. A rule that fires constantly and briefly is noise; tune or remove it |

## Reliability by service

Every service with its requests, **availability** (the share of requests not answered 5xx), server error rate, p95, and the incidents and anomalies it was involved in, **least available first**. Services without traffic show no availability rather than 100%.

## Slowest endpoints

Endpoints across all services ranked by p95 latency, with their service. The quickest way to find what to optimise next.

## Using Analytics in a weekly review

1. Set the range to **7 days**.
2. Read *Incidents opened*, *Time to acknowledge* and *Time to resolve*. Compare with last week's notes.
3. Read *Most common causes* and *Services most involved*: pick one cause or one service to improve.
4. Check *Alert rules that fired most* for noisy rules.
5. Check the bottom of *Reliability by service* and the top of *Slowest endpoints*.

## Related

- [Metrics and formulas](../reference/metrics.md): availability, MTTA and MTTR definitions
- [API reference: analytics](../reference/api-alerts-analytics.md#analytics)
