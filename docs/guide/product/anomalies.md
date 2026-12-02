# Anomalies

An anomaly is a measurement that moved far away from **its own** recent baseline and stayed there: *p95 latency 2,475 ms is far above its usual 286 ms (8.7x)*. PulseOps checks every active service every minute, without any setup and without thresholds to tune.

## Why baselines instead of thresholds

A fixed threshold such as "p95 over 500 ms" is wrong for most services: too strict for a report generator that always takes two seconds, far too loose for a cache that normally answers in 3 ms. PulseOps compares each measure with how **that service** behaved over the last three hours, so a slow service is not always red and a fast one is not ignored when it doubles. (For fixed thresholds you choose yourself, use [Alerts](alerts.md).)

## What is checked

Every minute, for every service that sent data in the last 15 minutes:

| Measure | Direction | Also per endpoint |
|---|---|---|
| **Request rate** (requests per second) | Spike **or drop** | Yes, for the 10 busiest endpoints |
| **p95 latency** | Rise | Yes |
| **Server error rate** (5xx) | Rise | Yes |
| **Database p95** | Rise | — |
| **Connection-pool use** (in use ÷ maximum) | Rise | — |

## How a finding is decided

```text
 baseline: the previous ~3 hours, one value per minute          evaluation: the last 5 minutes
 ──────────────────────────────────────────────────────────────┬───────────────────────────
 usual value  = median of the baseline                           observed = median of the 5
 usual spread = robust spread (MAD), with a sensible minimum     minutes
                                                                 score = (observed − usual) ÷ spread
```

A finding needs **all** of the following:

1. **A big score.** The observed value is at least 3.5 spreads away from usual (at the default *medium* sensitivity; *low* needs 4.5, *high* 3.0).
2. **A sustained change.** The *median* of the last five minutes must move, so one bad minute never triggers it; most of the window has to agree.
3. **A change that matters.** Minimum practical changes stop tiny wobbles on very stable services: for example latency must rise by at least 50 ms **and** to at least 1.5× usual; errors must rise by 2 percentage points with at least 5 failed requests. All the minimums are in [Detection rules](../reference/detection-rules.md).
4. **Enough history.** At least 30 usable baseline minutes. Until then the series is reported as *not judged yet*.

Minutes with fewer than 3 requests are ignored for latency, so a quiet night does not produce noise. For request rate, a minute with no requests counts as zero, because silence is exactly what a drop looks like.

## Severity

| Measure | Low | Medium | High | Critical |
|---|---|---|---|---|
| p95 latency, database p95 | under 2.5× usual | 2.5× | 5× | 10× |
| Error rate | under 5% | 5% | 10% | 25% |
| Connection pool | under 70% | 70% | 85% | 95% |
| Request-rate spike | under 5× | 5× | 10× | — |
| Request-rate drop | — | 50–75% lower | 75% lower | 90% lower |

## The Anomalies screen

**Respond → Anomalies** starts with a line about detection itself, for example *Detection runs every minute, last 20 seconds ago: 42 series checked, 3 not judged yet (insufficient history)*. If the ML service cannot be reached it says *The last detection run failed* instead, and no anomalies are found until it is back.

Filters: **Status** (*Active*, *Recovered*, *Dismissed*, *All*), **Minimum severity**, service, and the time range.

| Column | Meaning |
|---|---|
| **Severity** | Low, medium, high or critical |
| **What changed** | The finding in words, and the scope: the whole service, or one endpoint such as `GET /api/orders/{id}` |
| **Service** | Where it happened |
| **Observed** / **Usual** | The value now and the baseline |
| **Detected** | When it was first found |
| **Status** | *Open*, *Linked* (part of an incident), *Recovered* or *Dismissed* |

### Lifecycle

- While the change continues, the **same** anomaly is updated each minute (its last-seen time and occurrence count grow) rather than creating new ones. There is at most one active anomaly per service, measure and scope.
- When the change stops, it is **resolved automatically** after 10 minutes without recurrence: *Recovered*.
- New anomalies are grouped into [incidents](incidents.md) after every detection run.

### Dismissing a false positive

If an anomaly is not a problem (a planned load test, a known maintenance window), members, admins and owners can **Dismiss** it. It stops counting as active and is audited. If the same change continues, detection reports it again as a new anomaly.

## Known limits

- **No daily or weekly patterns.** A normal morning traffic ramp can look like a spike against a quiet night. If that is noisy for you, use a lower sensitivity (`PULSEOPS_ANOMALY_SENSITIVITY=low`).
- **A problem that lasts for hours becomes the new normal.** After about 90 minutes it starts to dominate the baseline and is no longer reported as unusual. Incidents already opened stay open.
- **Detection needs the ML service.** When it is down, nothing is detected and incidents are not auto-resolved; the status line says so.

## Related

- [Incidents](incidents.md): how anomalies are grouped
- [Detection rules](../reference/detection-rules.md): every number used above
- [ML service](../self-hosting/ml-service.md): running and configuring detection
