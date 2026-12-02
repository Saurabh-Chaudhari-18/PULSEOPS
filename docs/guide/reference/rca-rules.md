# Root-cause rules

The exact rules root-cause analysis uses to rank hypotheses. The [Root cause analysis](../product/root-cause-analysis.md) page explains how to read the result; this page lists every rule, what makes it fire, and what moves its confidence.

## How scoring works

For every service affected by the incident, PulseOps compares the **period** of the problem with the **baseline** just before it:

| | Rule |
|---|---|
| Period | From 5 minutes before the first anomaly's window to the resolution (or now). At least 10 minutes, at most 6 hours. |
| Baseline | The same length of time immediately before the period: at least 30 minutes, at most 6 hours |

Each rule then:

1. needs a **trigger**, a primary signal, to fire at all;
2. starts at a **base confidence**;
3. **adds** weight for each independent observation that supports it (listed under *Observations*);
4. **subtracts** weight for each observation that argues against it (listed under *Against*).

Confidence is kept between 0 and **0.9**: the analysis ranks explanations by evidence, it never claims certainty. Hypotheses below **0.25** are dropped, at most **4** are shown, best first. When none is left, the fallback *No single cause stands out* (0.15) lists what changed.

| Label | Confidence |
|---|---|
| likely | 0.7 or more |
| possible | 0.45 or more |
| weak | below 0.45 |

### Notation

*"Rose 2× and +50"* means: now at least twice the baseline **and** at least 50 higher (in the measure's unit). If there was no baseline value, only the absolute amount applies. *"Fell to half"* means now at most 50% of a baseline of at least the stated amount.

## Slow database

Code `slow_database`, base **0.45**.

**Trigger:** the service's database p95 rose 2× and +50 ms, and is at least 100 ms.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.15 | Request p95 rose 1.5× and +50 ms |
| Supports | +0.15 | Database calls take at least half of request time |
| Supports | +0.10 | One statement dominates: its p95 rose 3× or more, or it takes at least half of database time |
| Supports | +0.05 | The connection pool is at least 90% used |
| Against | −0.20 | Request latency did not rise (less than 1.2× and +20 ms): users may not be affected |

Evidence: the dominant statement and its slowest trace.

## Connection pool exhaustion

Code `pool_exhaustion`, base **0.45**.

**Trigger:** pool utilisation reached 90%, or any request waited for a connection.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.15 | Requests waited for a connection (and utilisation is known) |
| Supports | +0.10 | Request p95 rose 1.5× and +50 ms |
| Supports | +0.10 | Server error rate rose 3× and +1 point |
| Supports | +0.05 | Database p95 rose 2× and +50 ms (connections are held longer) |

## Database errors

Code `database_errors`, base **0.5**.

**Trigger:** at least 5 failed database calls, and the failure rate rose 3× and +5 points.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.20 | Server error rate rose 3× and +1 point |
| Supports | +0.05 | Database error messages are available (the most common is shown) |

## Slow dependency

Code `slow_dependency`, base **0.45**.

**Trigger:** an outgoing call (to another service or an external system) with at least 5 calls, whose p95 rose 2× and +100 ms to at least 200 ms. The slowest such dependency is chosen.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.15 | Request p95 rose 1.5× and +50 ms |
| Supports | +0.10 | Database calls did not slow down (less than 1.5× and +20 ms) |
| Against | −0.15 | The database slowed down too (2× and +50 ms), which could explain the latency instead |

## Failing dependency

Code `failing_dependency`, base **0.45**.

**Trigger:** an outgoing call that failed at least 5 times, at a failure rate of at least 10%. The one with most failures is chosen.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.20 | Server error rate rose 3× and +1 point |

## Application errors

Code `application_errors`, base **0.35**.

**Trigger:** the server error rate rose 3× and +1 point.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.15 | New ERROR or FATAL log lines appeared (messages are grouped with numbers and IDs removed; the pattern that grew most is shown) |
| Supports | +0.10 | That one message accounts for at least half of the new error lines |
| Against | −0.15 | A *database errors*, *failing dependency* or *pool exhaustion* hypothesis was found for the same service, which may be the real source |

The title names the error message when there is one: *Application error: NullPointerException in …*.

## Traffic surge

Code `traffic_surge`, base **0.4** if the service was hurt (p95 rose 1.5× and +50 ms, or errors rose 3× and +1 point), otherwise **0.2**.

**Trigger:** requests per second rose 2× and +0.5.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.10 | Request p95 rose 1.5× and +50 ms |
| Supports | +0.10 | Server error rate rose 3× and +1 point |
| Supports | +0.15 | CPU peaked at 80% or more |
| Supports | +0.10 | The connection pool reached 90% |

## Resource saturation

Code `resource_saturation`, base **0.35**. Titled *CPU saturation* or *Memory pressure*.

**Trigger:** CPU peaked at 85% or more, or heap memory at 90% or more of its limit. Needs JVM runtime metrics.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.10 | Both CPU and heap are high |
| Supports | +0.15 | Request p95 rose 1.5× and +50 ms |
| Against | −0.10 | Traffic rose 2× and +0.5 req/s, which may be the real driver |

## Traffic drop

Code `traffic_drop`, base **0.45**.

**Trigger:** requests per second fell to half or less, from a baseline of at least 0.2 per second.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.15 | No requests at all in the period |

Steps point at what sits **in front** of the service: load balancer, DNS, gateway, an upstream service or a client release.

## Recent deployment

Code `recent_deployment`, base **0.45** if the deployment was within 15 minutes of the problem's start, otherwise **0.3**.

**Trigger:** a deployment of the service from **60 minutes before** the problem began to **15 minutes after** (detection marks the start slightly early). The newest such deployment is used. Deployments can be detected from `service.version`, announced by a pipeline or recorded by hand.

| Effect | Weight | When |
|---|---|---|
| Supports | +0.10 | Server error rate rose 3× and +1 point |
| Supports | +0.10 | Request p95 rose 1.5× and +50 ms |
| Supports | +0.10 | An ERROR or FATAL message appeared that was never seen in the baseline |
| Against | −0.10 | None of the three above: nothing visibly changed in the service's own behaviour |
| Against | −0.10 | Traffic also rose 2× or fell by half, which can cause problems on its own |

Evidence: the version, the previous version, the commit, the environment, how the deployment was recorded, and error or slow traces. Steps compare the two versions and suggest a rollback to the previous one.

## Undetermined

Code `undetermined`, confidence **0.15**. Shown only when no other hypothesis reaches 0.25. It lists up to five of the incident's anomalies and general steps, such as checking for deployments or configuration changes just before the problem began and the health of the databases and services the affected services depend on.

## Similar past incidents

Separately from the rules, the incident's title, summary, anomaly descriptions and hypotheses are compared with every **resolved or closed** incident of the last 365 days using TF-IDF cosine similarity. Up to **3** with a similarity of at least **0.2** are shown, with the words they share and their resolution notes.

## Limits

- Hypotheses are **per service**. A cause in something that sends no telemetry (a managed database, a third-party API) appears only indirectly, as a slow or failing dependency or database.
- The weights were chosen by hand and checked against test scenarios and live tests; they are not calibrated on a large set of labelled incidents.
- Signals come from raw telemetry, so an incident older than raw retention can't be re-analysed with full evidence.
