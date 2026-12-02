# What is PulseOps?

PulseOps is an observability and incident-intelligence platform you run yourself. It receives telemetry from your applications, shows how every service is performing, detects when a service stops behaving like itself, groups related problems into incidents and suggests the most likely causes, with the evidence for each.

## The problem it solves

When something goes wrong in production, the questions are always the same: *Is anything broken right now? Since when? Who is affected? What changed? Where do I look first?* Answering them usually means jumping between dashboards, log files, a tracing tool and the deployment history, often at night.

PulseOps puts those answers in one place:

- **Is anything broken?** The [Overview](../product/overview.md) lists the services that need attention, worst first, and the sidebar shows how many incidents are active.
- **Since when, and how bad?** [Anomaly detection](../product/anomalies.md) compares every service with its own recent behaviour and says, in words, what moved and by how much.
- **What changed?** [Deployments](../product/deployments.md) are detected automatically from the version your services report, and every chart marks them.
- **Are we keeping our promises?** [Service levels](../product/service-levels.md) track objectives such as *99.9% of checkout requests succeed* and how much error budget is left; [Errors](../product/errors.md) groups every exception into issues with an owner and a status.
- **What happened while nobody was looking?** [Replay](../product/replay.md) runs detection again over a past period and shows the incidents it would have found, with their likely causes.
- **Where do I look first?** Each [incident](../product/incidents.md) gathers the slowest and failing traces, error logs and slowest database statements of its period, and [root cause analysis](../product/root-cause-analysis.md) ranks hypotheses such as *slow database queries*, *failing downstream dependency* or *deployment of version 2.5.0*, each with the numbers behind it and the steps to confirm it.

## How it works

```text
 Your applications                         PulseOps
 ─────────────────                         ────────────────────────────────────────────────
 Java agent / OTel SDK ──OTLP/HTTP──┐
 Any HTTP client ───────REST JSON───┼──►  Ingestion ──► Storage (PostgreSQL)
 CI/CD pipeline ───deployment call──┘        │              │
                                             │              ├──► Screens: overview, services, APIs,
                                             │              │    database, logs, traces, dependency map
                                             ▼              │
                                     Every minute:          │
                                     detection (ML service) ─► anomalies ─► incidents ─► root-cause analysis
                                     alert rules ───────────► notifications (email, Slack, webhook)
```

1. **Collect.** Your services send telemetry with an [integration key](../admin/integration-keys.md): standard OpenTelemetry (traces, logs and metrics over OTLP/HTTP) or a simple [REST API](../send-data/rest-api.md). Secrets are redacted on arrival.
2. **Understand.** PulseOps turns spans into per-endpoint request statistics, database-call statistics, a [dependency map](../product/dependency-map.md) and linked logs and traces.
3. **Detect.** Every minute, the [ML service](../self-hosting/ml-service.md) compares each service's request rate, latency, errors, database time and connection-pool use with its own baseline.
4. **Correlate.** Related anomalies in one application become one [incident](../product/incidents.md), which resolves itself when everything recovers.
5. **Explain.** [Root cause analysis](../product/root-cause-analysis.md) compares the incident period with the period before it and ranks up to four hypotheses.
6. **Notify.** [Alert rules](../product/alerts.md) send email, Slack or webhook messages when thresholds are crossed and again when they recover.

## What is included

| Area | What you get |
|---|---|
| Onboarding | Organizations, applications and services; a step-by-step connection guide per technology; keys shown once, with expiry, rotation and revocation; a service only counts as connected once real data arrives |
| Monitoring | Throughput, error rate and p50/p95/p99 latency per service and per endpoint; JVM runtime; database statements, slow and failed calls, connection pool |
| Logs and traces | Searchable logs with a volume chart; trace search and a span waterfall; logs, traces and database calls linked to each other |
| Dependency map | Which services call which, and which databases, queues and outside APIs they depend on, with traffic, failures and latency per connection |
| Deployments | Versions detected from telemetry, announced by pipelines or recorded by hand; marked on charts and used in analysis |
| Errors | Exceptions and error lines grouped into issues; new and regressed issues per release; resolve, ignore, assign |
| Service levels | Availability and latency objectives, error budgets, burn rates and burn-rate alerts |
| Replay | Detection over any past period, minute by minute, with root-cause analysis; nothing live changes |
| Intelligence | Anomaly detection that knows daily and weekly patterns, automatic incidents, root-cause hypotheses, similar past incidents |
| Alerts | Threshold rules on services or incidents; email, Slack and webhook delivery with retries and history |
| Analytics | Organization-wide traffic, slowest endpoints, time to acknowledge and resolve, reliability per service |
| Administration | Four roles, an audit log, data retention per data type, multi-organization accounts |

## What it does not do (yet)

Being clear about limits saves you time:

- **No infrastructure monitoring.** PulseOps watches applications through their telemetry. It does not collect host, Kubernetes or network metrics on its own.
- **Daily and weekly patterns need a week of history.** Detection compares with the same time yesterday and a week ago, so a normal morning ramp-up is not reported, but only once a service has that history. Other cycles (monthly batches, holidays) are not learned. See [detection rules](../reference/detection-rules.md#daily-and-weekly-patterns).
- **No gRPC or JSON OTLP.** OpenTelemetry data must use OTLP/HTTP with protobuf encoding (the default for most exporters).
- **No email invitations.** A person needs a PulseOps account before an owner or admin can add them.
- **Measured load numbers are not published yet.** It is built for small and medium installations and runs on an 8 GB machine.

The full list is in [known limitations](../reference/known-limitations.md).

## Who it is for

- **Development teams** who want production visibility without a monthly bill or sending data to a third party.
- **Platform and SRE teams** who need one place for incidents across many services and applications.
- **Companies offering monitoring to others:** the same code runs as a multi-tenant service, with organizations separated by membership checks and PostgreSQL row-level security.

## Next steps

:::cards
- [Quickstart](quickstart.md) — Get PulseOps running.
- [Core concepts](concepts.md) — The vocabulary used everywhere else.
:::
