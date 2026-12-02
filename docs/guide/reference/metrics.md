# Metrics and definitions

What every number on the screens means and how it's calculated. When two screens show the same name, they mean the same thing.

## Requests

| Measure | Definition |
|---|---|
| **Requests** | Incoming HTTP requests: OpenTelemetry **server** spans with an HTTP method, plus REST `performance` events with a route or path. Outgoing calls are not requests; they appear on the dependency map. |
| **Throughput**, **Requests per second** | Requests divided by the length of the period in seconds. For a period ending now, divided by the time elapsed. |
| **Server errors** | Requests answered with a **5xx** status |
| **Client errors** | Requests answered with a **4xx** status. Shown separately and **not** counted as errors: a 404 for a missing order is the service working correctly. |
| **Server error rate**, **Error rate** | Server errors ÷ requests |
| **Availability** | 1 − server error rate: the share of requests not answered 5xx. Empty when there were no requests. |

## Latency

| Measure | Definition |
|---|---|
| **p50** (median) | Half the requests were faster than this |
| **p95** | 95% of requests were faster than this; the usual measure of what users experience |
| **p99** | 99% were faster; the slow tail |
| **Average** | Total duration ÷ requests. Easily pulled up by a few very slow requests, so prefer p95. |
| **Max** | The slowest single request |

**How request percentiles are computed.** Each minute, each endpoint's durations are counted into a histogram with fixed buckets (1, 2, 5, 10, 25, 50, 75, 100, 150, 200, 300, 400, 500, 750 ms, 1, 1.5, 2, 3, 5, 7.5, 10, 15, 30, 60 s). For any period, the histograms are **added** and the percentile is read from the sum, interpolating inside the bucket. This is accurate to within a bucket's width, and, unlike averaging per-minute percentiles, correct over any period.

**Database percentiles** are exact: they're computed from the individual calls.

## Health

A service's health is judged on the period you're looking at:

| Health | Request rule | Database rule |
|---|---|---|
| **No data** | No requests | No calls |
| **Healthy** | None of the below, or fewer than **20** requests (too few to judge) | None of the below |
| **Warning** | Server error rate **1%** or more, or p95 **500 ms** or more | Failed calls 1% or more, or p95 **200 ms** or more |
| **Critical** | Server error rate **5%** or more, or p95 **1,000 ms** or more | Failed calls 5% or more, or p95 1,000 ms or more |

Health always comes with its reasons in words, such as *p95 latency 1,240 ms is above 1,000 ms*. These fixed thresholds are separate from [anomaly detection](detection-rules.md), which compares each service with its own normal.

## Database

| Measure | Definition |
|---|---|
| **Calls** | Spans with `db.system` (one per statement executed) |
| **Slow calls** | Calls slower than 500 ms (adjustable in the API with `slowMs`) |
| **Failed calls** | Calls whose span status is error |
| **Total time** | The sum of all call durations. The best guide to where database time goes. |
| **Share of database time** | A statement's total time ÷ all statements' total time |
| **Statement** | The statement's shape: literals replaced with `?`, `IN (…)` lists collapsed, at most 500 characters |

## Connection pool

| Measure | Definition |
|---|---|
| **In use** | Connections currently lent out (`db.client.connection.count` with state `used`) |
| **Idle** | Open connections not in use |
| **Maximum** | The pool's limit |
| **Pending** | Requests waiting for a connection. Anything above zero means requests are queuing. |
| **Utilisation** | In use ÷ maximum. Anomaly detection watches it. |

Several pools of one service are added together.

## Runtime (JVM)

| Measure | From |
|---|---|
| **CPU** | `jvm.cpu.recent_utilization`: the share of available CPU the process used |
| **Heap memory** | `jvm.memory.used` and `jvm.memory.limit` for heap pools, added up |
| **Threads** | `jvm.thread.count` |
| **Loaded classes** | `jvm.class.count` |

## Service levels

| Measure | Definition |
|---|---|
| **Good request** | Availability SLO: not answered 5xx. Latency SLO: finished within the threshold. |
| **SLI**, **Good requests** | Good requests ÷ all requests in the SLO's window |
| **Error budget** | The share allowed to be bad: 100% − target. 99.9% allows 0.1%. |
| **Error budget left** | 1 − bad requests ÷ (error budget × all requests). Below 0: the objective is missed. |
| **Burn rate** | (Bad ÷ all requests over a period) ÷ error budget. 1× spends the budget exactly by the end of the window. |
| **Budget lasts** | Budget left × window ÷ the last six hours' burn rate |

Latency SLOs count from the same histograms as request percentiles, with the threshold on a bucket bound, so the count of fast requests is exact.

## Errors

| Measure | Definition |
|---|---|
| **Issue** | Error lines with the same fingerprint in one service: exception type and top three application frames, or logger and message shape |
| **Events** | Error lines of an issue in the period |
| **New** | First seen in the period |
| **Regressed** | Resolved, then happened again |

## Time buckets

Charts plot evenly spaced points. The step is chosen so a chart has at most 360 points:

| Range | Step |
|---|---|
| Up to 6 hours | 1 minute |
| Up to 30 hours | 5 minutes |
| Up to 90 hours | 15 minutes |
| Up to 15 days | 1 hour |
| Longer (up to 31 days) | 6 hours |

A point with no data is drawn as a **gap**, never as zero. Every chart offers **Show table** for the exact numbers.

## Incidents and analytics

| Measure | Definition |
|---|---|
| **Time to acknowledge** | From detection to the first acknowledgement |
| **Time to resolve** | From detection to resolution |
| **Active incidents** | Open, investigating or acknowledged |
| **Serious anomalies** | High or critical |

Analytics shows both the average and the median for times, because one long incident can pull the average far from the typical case.
