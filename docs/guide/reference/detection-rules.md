# Detection rules

The exact rules anomaly detection uses. The [Anomalies](../product/anomalies.md) page explains the ideas; this page gives every number.

## What is checked

Every minute, for every service that sent data in the last **15 minutes**:

| Series | Metric code | Per endpoint too |
|---|---|---|
| Requests per second | `request_rate` | Yes, for the 10 busiest endpoints |
| p95 latency (ms) | `response_latency` | Yes |
| Server error rate (0–1) | `error_rate` | Yes |
| Database p95 (ms) | `db_duration` | No |
| Connection-pool utilisation, in use ÷ maximum (0–1) | `connection_utilization` | No |

Each series is one value per minute over the last **180 minutes**. The newest minutes are left out for 20 seconds, so a minute still being exported isn't judged half-full. At most 200 series are sent per service.

## The calculation

For each series, the last **5** minutes are the **evaluation window**; everything before them is the **baseline**.

1. **Usual value**: the median of the baseline.
2. **Spread**: 1.4826 × the median absolute deviation (MAD) of the baseline, which estimates the standard deviation without being thrown off by outliers. It is never smaller than the metric's **spread floor** (table below), so a perfectly flat baseline can't turn a tiny wobble into a huge score.
3. **Observed value**: the median of the evaluation window. At least 3 of the 5 minutes must be usable; one odd minute can't move a median of five.
4. **Score**: (observed − usual) ÷ spread, a robust z-score.

## When a finding is raised

**All** of these must hold:

| Condition | Rule |
|---|---|
| Enough history | At least **30** usable baseline minutes. Otherwise the series is reported as *not judged yet (insufficient history)*. |
| Big enough score | At least the sensitivity's threshold: **3.0** (`high`), **3.5** (`medium`, default), **4.5** (`low`) |
| Big enough change | At least the metric's **minimum change** above the usual value |
| Big enough ratio | At least the metric's **minimum ratio** × the usual value |
| Metric-specific | See *Notes* |

### Per-metric minimums

| Metric | Spread floor (absolute / share of usual) | Minimum change | Minimum ratio | Notes |
|---|---|---|---|---|
| `response_latency` | 5 ms / 10% | +50 ms | 1.5× | Minutes with fewer than 3 requests are ignored |
| `db_duration` | 2 ms / 10% | +20 ms | 1.5× | Minutes with fewer than 3 calls are ignored |
| `error_rate` | 0.5 points / 25% | +2 percentage points | none | At least **5 failed requests** in the evaluation window |
| `request_rate`, spike | 0.02 req/s / 10% | +0.2 req/s | 2× | Minutes with no data count as 0 |
| `request_rate`, drop | as above | −0.2 req/s | to **half** or less | The usual rate must be at least 0.2 req/s |
| `connection_utilization` | 2 points / 10% | +20 points | 1.25× | The pool must be at least **50%** used |

Only `request_rate` is checked in both directions. The others are checked upward only: a service getting faster or making fewer errors isn't a problem.

## Daily and weekly patterns

A finding against the last three hours is checked once more against the **same time of day on earlier days**: yesterday and seven days ago, each from 15 minutes before the evaluation window to 15 minutes after it.

| Rule | Value |
|---|---|
| Earlier days compared | Yesterday and 7 days ago |
| Usable minutes needed per day | 15 |
| Days that must agree | 2 |

For each earlier day with enough data, PulseOps works out that day's usual value and spread the same way as the baseline, and applies the same tests: the score threshold, the minimum change and the minimum ratio (for drops: falling to half). The finding is **dropped** when it fails those tests against **every** earlier day and at least two days had enough data. It is then counted on the Anomalies screen as *changed but usual for this time of day*.

When the finding survives, its description adds *also unusual for this time of day (usually …)* with the lowest of the days' usual values (for a drop, the highest), and that value is stored as evidence (`usualForTimeOfDay`).

Requiring two days means one bad day can't hide another: a repeat of yesterday's outage at the same time is still reported, because a week ago was normal.

## Severity

| Metric | Low | Medium | High | Critical |
|---|---|---|---|---|
| `response_latency`, `db_duration` (observed ÷ usual) | below 2.5× | 2.5× | 5× | 10× |
| `error_rate` (observed) | below 5% | 5% | 10% | 25% |
| `connection_utilization` (observed) | below 70% | 70% | 85% | 95% |
| `request_rate` spike (observed ÷ usual) | below 5× | 5× | 10× | never |
| `request_rate` drop (how much lower) | never | 50% to 75% | 75% | 90% |

## Life of an anomaly

- There is at most **one active anomaly per service, metric and scope** (the whole service, or one endpoint).
- While the change continues, that anomaly is **updated** each minute: last seen, occurrences, observed value and severity.
- After **10 minutes** without the change recurring, it is **resolved** automatically (*Recovered*).
- A member can **dismiss** an active anomaly. If the same change continues, a new anomaly is raised.

## From anomalies to incidents

After each run, new anomalies in an application:

- join that application's **active automatic incident**, if there is one; otherwise
- **open a new incident** when there are at least two of them, or one is high or critical.

A single low or medium anomaly stays on its own, visible on the Anomalies screen. The incident's severity follows its worst anomaly, and the incident resolves itself when all its anomalies have ended (unless someone has acknowledged it or is investigating).

## What detection can't do

- **Patterns need a week of history.** Until a service has data from a week ago, it is judged on the last three hours alone, and a normal morning ramp-up can look like a traffic spike. Cycles other than daily and weekly (month-end batches, holidays) are not learned. Database p95 comes from raw database calls, kept 7 days by default, so the week-ago comparison may be missing for it.
- **Long problems become normal.** A change that lasts longer than about 90 minutes gradually becomes the baseline and stops being reported. Use [alert rules](../product/alerts.md) for fixed limits that must always hold.
- **The ML service must run.** While it's down, nothing is detected and incidents aren't resolved automatically.

## Tuning

| Want | Do |
|---|---|
| Fewer findings overall | `PULSEOPS_ANOMALY_SENSITIVITY=low` |
| More, earlier findings | `PULSEOPS_ANOMALY_SENSITIVITY=high` |
| Ignore a planned event | Dismiss its anomalies |
| Stop detection | `PULSEOPS_ANOMALY_DETECTION=false` |
| Run less often | `PULSEOPS_ANOMALY_INTERVAL=120s` |
