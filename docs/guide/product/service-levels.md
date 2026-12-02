# Service levels

A **service level objective** (SLO) is a promise about how reliable a service must be, written as a number: *99.9% of checkout requests succeed over 30 days*, or *95% of order pages load within 1 second over 7 days*. The small share allowed to fail is the **error budget**. PulseOps shows how much of each budget is left, how fast it is being spent, and can page someone before it runs out.

**Insights → Service levels** lists every objective. Everyone can read them; owners and admins create and change them.

## Why use SLOs

Fixed alert thresholds ask "is this number high right now?" and page for every short blip. An SLO asks a better question: *at this rate, will we break our promise?* A one-minute spike that costs 1% of the budget can wait until morning; a steady leak that will spend the whole budget by Thursday cannot. Teams also use the budget to decide what to work on: plenty left, ship features; nearly spent, fix reliability first.

## Create an SLO

Select **New SLO** and fill in:

| Field | Meaning |
|---|---|
| **Name** | For example *Checkout availability* |
| **Service** | The service the promise is about |
| **What counts as a good request** | **It succeeds (no 5xx)**: an *availability* objective. **It is fast enough**: a *latency* objective. |
| **Target (%)** | The share of requests that must be good, from 50 to 99.999. The form shows the budget as outage time: 99.9% over 30 days allows about 43 minutes. |
| **Over a rolling** | 7, 14, 28 or 30 days. The window always ends now and moves forward every minute. |
| **Fast enough means within** | Latency objectives only: 100 ms, 200 ms, 500 ms, 1 s and so on. The choices match PulseOps' latency buckets, so the count of fast requests is exact, not estimated. |
| **Only one endpoint** | Tick to limit the objective to one method and route, such as `POST /api/checkout`. Use the route template exactly as shown under **Endpoints**. |

Good requests are counted from the per-minute request data PulseOps already keeps, so an SLO shows figures for the past at once, as far back as that data goes.

> [!TIP]
> Start with one availability SLO for the most important user journey (checkout, sign-in) at a target a little below what you achieve today. 99.5% you meet beats 99.99% you miss every week.

## The list

Each objective shows:

- **Status**: *Healthy*; *At risk* (less than 25% of the budget left, or burning at 14.4× over the last hour, or 6× over six hours); *Budget spent* (the objective is missed over the window); *No data*.
- **Now**: the share of good requests over the window, against the target.
- **Error budget left**, with a bar.
- **Burn rate (1 h)**: how many times faster than allowed the budget is being spent right now.

Objectives with a spent budget come first, then those at risk.

## An SLO's page

| Part | Shows |
|---|---|
| **Good requests** | The share over the window, the target, and how many requests were judged |
| **Error budget left** | In percent, and as the number of bad requests still allowed |
| **Burn rate** | Over the last hour, with 6 h and 24 h |
| **Budget lasts** | How long the budget left lasts at the last six hours' rate, with advice in words |
| **Error budget left chart** | The budget burning down across the window. A steep drop is an incident; a steady slope is a leak. Below zero, the objective is missed. |
| **Good requests chart** | The share of good requests per hour (or per 6 hours on 28- and 30-day windows), against the target line |
| **Burn-rate alerts** | The alert rules watching this SLO |

### Understanding the burn rate

| Burn rate | Means |
|---|---|
| 0× | No bad requests |
| below 1× | Within budget: at this pace, some budget will be left at the end of the window |
| 1× | Exactly on budget |
| 6× | A 30-day budget gone in five days |
| 14.4× | A 30-day budget gone in about two days; 2% of it every hour |

## Alert on burn rate

On an SLO's page, **Add the recommended alerts** creates the pair Google's SRE workbook recommends, with the channels you choose:

| Rule | Fires when | Severity |
|---|---|---|
| *<name>: fast burn* | The budget burns at 14.4× or more over the last hour **and** the last 5 minutes | High |
| *<name>: slow burn* | 6× or more over the last 6 hours **and** the last 30 minutes | Medium |

The second, short window makes the alert stop soon after the burning does, instead of staying red for an hour. You can also create your own rules under **Alerts → Rules → New rule** with **Alert when: SLO burn rate**; see [Alerts](alerts.md).

## How it is measured

- **Availability**: a request is bad when it is answered with a 5xx status. 4xx answers count as good: the service worked; the client asked for something wrong.
- **Latency**: a request is bad when it took longer than the threshold, whatever its status.
- **Budget left** = 1 − bad requests ÷ (allowed share × all requests in the window).
- **Burn rate** over a period = (bad ÷ all requests in it) ÷ allowed share.
- The window ends at the last complete minute. Figures on the list are refreshed at most once a minute.

## Limits

- The window can't be longer than how long per-minute request data is kept: 30 days by default ([Data retention](../admin/data-retention.md)).
- An SLO is about one service or one endpoint. Objectives across several services, calendar-month windows and SLOs on custom metrics aren't available yet.
- Deleting an SLO deletes its burn-rate rules and their history. Request data is not affected.

## Related

- [Alerts](alerts.md)
- [Metrics and definitions](../reference/metrics.md#service-levels)
- [Service levels, errors and replay API](../reference/api-reliability.md#service-level-objectives)
