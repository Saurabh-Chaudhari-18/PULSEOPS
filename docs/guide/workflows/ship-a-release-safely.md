# Ship a release safely

A release routine that tells you within minutes whether a new version made things worse, and gives you the evidence to roll back with confidence.

## Set up once

1. **Report the version.** Set `service.version` on every service ([Java](../send-data/java.md#report-the-version), [other SDKs](../send-data/opentelemetry-sdks.md)). New versions then appear as markers by themselves.
2. **Announce from the pipeline.** Add the deployment call at the end of your deploy job, with the commit and a description ([Deployments from CI/CD](../send-data/deployments-from-ci.md)). The marker appears the moment the deploy finishes, before the first request.
3. **Alert on what users feel.** Rules on *Server error rate* and *p95 latency* for the services you release, and an *Incident opened* rule to the team channel ([Set up on-call alerts](set-up-on-call-alerts.md)).

## Before you deploy

Open the service's **Performance** tab with the **last 6 hours**, and note its normal error rate, p95 and throughput. If an incident is already open on the service, finish that first: two changes at once make both harder to read.

## During the rollout

Keep the service's **Performance** tab open with the **last hour** range. It refreshes every minute.

- The deployment marker appears, labelled with the version.
- Old and new instances report side by side during a rolling update; that's normal and creates no extra deployments.

## The first 15 minutes

This is when most bad releases show themselves. Watch:

| Signal | Where | Worry if |
|---|---|---|
| Server error rate | Performance tab | It moves at the marker, even slightly |
| p95 latency | Performance tab | It steps up at the marker and stays up |
| A single endpoint | **Endpoints**, sorted by **Most errors** or **Slowest (p95)** | One endpoint changed much more than the rest |
| New errors | **Observe → Errors**, the service, sorted by **Newest issues** | Any issue marked **New** or **Regressed** since the deploy |
| Error budget | **Insights → Service levels** | The burn rate jumps at the marker |
| Database | Database tab, sorted by **Most total time** | A new statement at the top, or many more calls per request |

If anomaly detection finds something, the incident's root-cause analysis checks deployments from an hour before the problem to 15 minutes after it. A deployment within 15 minutes of the start gets more weight. See [RCA rules: recent deployment](../reference/rca-rules.md#recent-deployment).

## Decide

- **All quiet after 15 minutes**: done. Leave the alert rules to cover the rest of the day.
- **Clearly worse**: roll back first, investigate after. Announce the rollback from the pipeline like any deploy, so the charts show exactly when the old version went back.
- **Unclear**: compare the 15 minutes after the marker with the same 15 minutes the day before (traffic changes with the time of day). If still unsure, roll back; a release that might be broken is cheaper to retry than to debug in production.

> [!WARNING]
> A rollback within the hour, while the newer version is still reporting from some instances, isn't detected from telemetry alone. Announce rollbacks from the pipeline, or select **Record a deployment** on the service's **Performance** tab.

## Afterwards

If the release caused an incident, write the version and what went wrong in the resolution notes. The next time a similar problem follows a deploy, [similar-incident search](../product/root-cause-analysis.md#similar-past-incidents) brings it up.
