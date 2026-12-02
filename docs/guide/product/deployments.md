# Deployments

PulseOps keeps a history of which version of each service was running when, marks every deployment on the service's charts, and checks deployments first when something breaks. Most problems start with a change; this is how PulseOps knows what changed.

## Three ways a deployment is recorded

| How | Shown as | Set up |
|---|---|---|
| **Detected from telemetry** | *Detected from telemetry* | Nothing, if your services report `service.version`. PulseOps notices when a new version starts sending data |
| **Announced by a pipeline** | *Announced by a pipeline* | Your CI/CD calls one endpoint after it deploys, with the version, commit and a description. See [Deployments from CI/CD](../send-data/deployments-from-ci.md) |
| **Recorded by a person** | *Recorded by a person* | An owner or admin selects **Record a deployment** on the service's **Performance** tab |

You can use all three. Announcing from the pipeline is the richest: it adds the commit and a description, and the time is exact.

### Detection from `service.version`

Every OpenTelemetry export carries resource attributes. Set the version there and PulseOps does the rest:

```bash
OTEL_RESOURCE_ATTRIBUTES=service.version=1.4.2,deployment.environment.name=production
```

PulseOps also reads `deployment.environment.name` (or the older `deployment.environment`) and the commit from `vcs.ref.head.revision` when present.

The rules, designed to record real deployments and nothing else:

- A version seen **for the first time** for a service is a new deployment.
- A version that comes back after **more than an hour** of absence, while another version was current, is a **rollback**, recorded as a new deployment.
- During a **rolling update**, old and new instances report side by side. That creates no extra deployments.
- An **announced** deployment is confirmed, not duplicated, when telemetry of that version arrives within 24 hours.

## Where deployments appear

- **Charts**: a dashed vertical line labelled with the version on the service's latency, throughput and error charts.
- **The Deployments panel** on the service's **Performance** tab: every version of the last 30 days with *Version*, *How it was recorded*, *Environment*, *What changed*, the commit, and when. Hover over the time for the exact date.
- **Root cause analysis**: a deployment from an hour before a problem began to 15 minutes after it is checked by the *recent deployment* rule (see below).

## Record a deployment by hand

Useful for changes that do not change the version: a configuration change, a feature flag, a database migration run separately.

1. Open the service and stay on the **Performance** tab.
2. In **Deployments**, select **Record a deployment**.
3. Enter the **Version** (required), and if you like the **Environment**, **Commit** (7 to 64 hexadecimal characters) and **What changed**.
4. Save. The deployment is recorded at the current time and audited.

To remove a wrong entry, select the delete icon on its row. A version still detected from running telemetry is recorded again within minutes.

## How deployments feed root-cause analysis

When an incident is analysed, the **recent deployment** rule looks for a deployment of each affected service from **60 minutes before** the problem began to **15 minutes after**. If it finds one, it proposes a hypothesis such as:

> **Deployment of version 2.5.0** — payment-service started running version 2.5.0 (previously 2.4.0) 3 minutes before the problem began.

Its confidence is higher when the deployment was within 15 minutes of the start, and when errors rose, latency rose or an error message never seen before appeared. It is lower when nothing measurable changed or traffic also shifted sharply. The suggested steps compare the two versions, suggest rolling back if the impact is serious, point at the commit, and remind you that if the problem continues after a rollback, the deployment was not the cause. See [Root-cause rules](../reference/rca-rules.md#recent-deployment).

## Limits

- Detection refreshes a version's *last seen* time about every five minutes, and treats a version as rolled back only after an hour's absence. A rollback within the hour, while the newer version still reports, is not detected. Announce such rollbacks from the pipeline.
- Telemetry without `service.version` cannot reveal deployments; announce them or record them by hand.

## Related

- [Ship a release safely](../workflows/ship-a-release-safely.md)
- [Deployments from CI/CD](../send-data/deployments-from-ci.md)
- [API reference: deployments](../reference/api-telemetry.md#deployments)
