# Replay

**Replay** runs anomaly detection again over a past period of telemetry that PulseOps has already stored, minute by minute, as if the data were arriving live. You get the anomalies and incidents detection would have reported, with a root-cause analysis for each incident, in seconds instead of waiting for the problem to happen again.

Open it from **Insights → Replay**, or **Replay a past period** on the **Anomalies** screen.

## When to use it

- **Look back at a period nobody was watching.** Live detection only judges the last few minutes. Telemetry that arrived while the ML service was stopped, data loaded from a backup or a test, or last night's slowdown you hear about in the morning: replay it and see what detection makes of it.
- **Try another sensitivity.** Replay the same period at *low*, *medium* and *high* and compare what each finds, before you change the server's setting.
- **Check that detection still catches a known problem.** Replay a period with an incident you know about after changing detection, rules or thresholds. If it is still found, with the same likely cause, nothing broke.
- **Explore without waiting.** The [demo data](../get-started/demo-data.md) can load its three problems as past data at once; replay finds them in a few seconds.

> [!NOTE]
> A replay never changes live data. Nobody is notified, no alert fires, and live anomalies, incidents and analytics stay exactly as they are. What it finds is kept with the replay and deleted with it.

## Start a replay

Select **Replay a past period** and choose:

| Field | Meaning |
|---|---|
| **What to replay** | All applications, one application (all its services), or one service. |
| **Period** | The last hour, 3, 12 or 24 hours, or **Choose dates** for any period from 15 minutes to 72 hours. An end time in the future counts up to now. |
| **Sensitivity** | **Low** reports only large changes; **Medium** is what live detection uses by default; **High** also reports smaller changes, with some noise. |

Select **Start replay**. The results page opens and shows progress; you can leave it, and the replay keeps running. A replay of an hour over a handful of services usually takes a few seconds, a day of data a few minutes. One replay runs at a time per organization; **Cancel replay** stops one and keeps nothing.

Starting, cancelling and deleting replays needs the same permission as working on incidents (owners, admins and members); anyone who can see incidents can see replays.

## Reading the results

The top of the page counts what was found: **incidents**, **anomalies**, the **minutes replayed** across how many services, and how long it took.

Each **incident** shows:

- its title and severity, when it started and ended (or *until the end of the period* if it had not recovered yet), and the services involved;
- **Likely causes**: the same [root-cause analysis](root-cause-analysis.md) a live incident gets, over the minutes the problem was visible, compared with the same length of time before it;
- **the anomalies** in the order detection found them: when, what changed, the observed and usual values, until when, and how many minutes in a row it was seen.

**Anomalies that did not become an incident** are listed last: as in live detection, one low or medium anomaly on its own does not open an incident.

A line under the counts says how many series could not be judged at some minutes, and why. The most common reason is that a series had too few minutes of data before that point, for example at the start of a service's history.

## How it works

For every minute of the period, replay builds exactly what live detection would have sent the [ML service](../self-hosting/ml-service.md) at that minute: three hours of history for each series, the busiest endpoints, and the same time yesterday and a week ago (see [Anomalies](anomalies.md)). It then follows the live rules: a repeat finding merges into the same anomaly, an anomaly ends after ten minutes without being seen, a high or critical anomaly, or two together, opens an incident, and later anomalies of the same application join it until all of them have ended.

Each service's data is read once for the whole period, which is why a replay is fast.

## Limits

- **15 minutes to 72 hours** per replay; replay a longer stretch in parts.
- **The data must still be there.** Per-minute request data is kept 30 days by default, database calls and logs for less (see [Data retention](../admin/data-retention.md)). Without data before the period starts, its first minutes have no history to compare with.
- **The ML service must be running.** If it is not, the replay fails and says so.
- **Results are read-only.** Replayed incidents cannot be acknowledged, assigned or resolved; they are a report.
- **The newest 20 finished replays are kept** per organization; older ones are deleted automatically, or delete one yourself.

## In the API

Replays are under `/api/v1/organizations/{orgId}/replays`: see [Reliability API](../reference/api-reliability.md#replay).
