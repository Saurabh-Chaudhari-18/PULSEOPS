# Known limitations

What PulseOps doesn't do yet, or does differently from what you might expect. Each item says how to work around it. The engineering list with every item's history is `docs/KNOWN_ISSUES.md` in the repository.

## Sending data

| Limitation | Work-around |
|---|---|
| OTLP over **gRPC** and **OTLP/JSON** aren't accepted, only HTTP with protobuf. | Set `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf`, or run an [OpenTelemetry Collector](../send-data/collector.md) to convert. |
| The REST endpoint accepts only **uncompressed** JSON. | Keep batches under 1 MiB. |
| Accepted batches waiting in the in-memory queue are **lost if the backend crashes** (a normal shutdown drains it). | Exporters' own retry covers most cases; a few seconds of data can be lost in a crash. |
| REST events are **not de-duplicated**; a retried batch that had in fact been accepted is stored twice. Retried OTLP exports de-duplicate spans, but the request figures derived from them can count twice. | Retry only on `429`, `503` and network errors. |
| REST `metric`, `business` and `custom` events are stored but **not shown** on any screen. | Send numbers you want to chart as OpenTelemetry metrics. |
| Metrics are kept as **one-minute aggregates**: no histogram buckets, no exemplars, and instances reporting the same gauge are averaged together. | |
| The runtime charts understand only the **OpenTelemetry Java agent 2.x** metric names. Other runtimes' metrics are stored but not charted. | |
| Error rate counts only **5xx** responses; 4xx are shown separately. | By design: a 404 is usually correct behaviour. |

## Monitoring and search

| Limitation | Work-around |
|---|---|
| Log search scans the time range; very large log volumes get slow. | Narrow the range; filter by service and level. |
| Very long ranges over many busy services can be slow (no pre-computed rollups yet). | Use shorter ranges, give PostgreSQL more memory. |
| Span events other than exceptions, and span links, aren't stored. | |
| Asynchronous consumers linked only by span links appear as queue edges, not as calls to the consuming service, on the dependency map. | |
| The dependency map covers at most 7 days. | |

## Detection, incidents and analysis

| Limitation | Work-around |
|---|---|
| **Daily and weekly patterns need a week of history**, and only daily and weekly cycles are learned (not month-end batches or holidays). | Dismiss, or use `low` sensitivity, while history builds up. |
| A problem that lasts **longer than about 90 minutes** gradually becomes the baseline and stops being reported. | Add [alert rules](../product/alerts.md) with fixed thresholds for what must always hold. |
| While the **ML service is down**, nothing is detected and incidents aren't resolved automatically. There's no built-in alert for it yet. | Check the Anomalies screen after maintenance. |
| Incidents group by **application and time**: two unrelated problems in one application at once share an incident; one problem across two applications opens two. | Read the linked anomalies and hypotheses to tell them apart. |
| An old incident's **evidence lists empty out** once its raw telemetry passes retention. The anomalies, analysis, timeline and notes remain. | Keep raw data longer if you review incidents late. |
| Root-cause weights are **hand-tuned**, not learned from labelled incidents. | Treat hypotheses as leads; check the evidence. |
| The analysed period starts a few minutes **before** the first anomaly, so a sudden **traffic drop** is averaged with normal minutes and often misses the *Traffic stopped reaching the service* rule (it needs traffic at half or less). | Read the anomalies themselves: a request-rate drop on every endpoint of a service points the same way. |
| A **rollback within the hour**, while the newer version still reports, isn't detected from telemetry. | Announce rollbacks from the pipeline or record them by hand. |

## Service levels and errors

| Limitation | Work-around |
|---|---|
| An SLO window can't be longer than the per-minute request data is kept (30 days by default). | Raise metrics retention before choosing a longer window. |
| SLOs cover one service or one endpoint; no calendar-month windows or SLOs on custom metrics. | One SLO per user-facing service or journey. |
| Error grouping is a heuristic: one problem reached by different code paths can become two issues, and two problems with the same top frames one. | Resolve duplicates together; the trace of an occurrence shows the real path. |
| No alert on *new* error issues yet. | Check **Errors** sorted by **Newest issues** after each release. |
| If counting an error batch fails, those lines are kept but missing from the issue's counts. | Rare; the log lines and their traces are still there. |

## Replay

| Limitation | Work-around |
|---|---|
| At most 72 hours per replay, and only as far back as the data is kept. | Replay a longer stretch in parts; raise retention if you need to look further back. |
| Over a long period, the busiest endpoints are chosen for the whole period, so an endpoint busy only briefly may not be judged on its own (the service as a whole still is). | Replay a shorter period around the time you care about. |
| Replayed incidents are a report: they can't be acknowledged, assigned or resolved. | Report a manual incident if one needs to be worked on. |
| A replay runs in the backend that accepted it; if that backend stops, the replay is marked failed. | Start it again. |

## Alerts

| Limitation | Work-around |
|---|---|
| Rules are evaluated once a minute, so an alert fires up to about **two minutes** after the condition starts. | |
| **Webhooks aren't signed**; a receiver can't prove a request came from PulseOps. | Use an unguessable URL; treat messages as notifications. |
| Webhook and Slack URLs are stored **unencrypted** in the database. | Encrypt backups and disks. |
| The internal-address check can be bypassed by **DNS rebinding**. | Block private and metadata addresses for the backend at the firewall. |
| No SMS, phone or built-in on-call rotation. | Use a webhook to a paging service. |

## Accounts and organizations

| Limitation | Work-around |
|---|---|
| **No email invitations**: a person must register before they can be added. | Ask them to register first. |
| **No single sign-on** (SAML, OIDC). | |
| **No personal API tokens**; scripts sign in as a person. | Use a dedicated Viewer account for read-only scripts. |
| Users can't **delete their account** or **export their data**. | An operator can do it in the database on request. |
| Deleting an **organization** or a **service** is available in the API only. Deleting an organization is a soft delete: some rows stay until an operator removes them. | Archive services in the web app instead. |
| Every member, viewers included, can see the **email addresses** of other members. | |
| With email verification **off**, registering reveals whether an email already has an account. | Turn verification on with SMTP for shared installations. |
| Access tokens can't be revoked before their **15-minute** expiry. Removing a member, however, takes effect on their next request. | |

## Operations

| Limitation | Work-around |
|---|---|
| **Rate limits** are counted per backend instance. | Fine for one instance; plan a shared limiter for a large hosted service. |
| No published **load-test results** yet. | Run `performance/jmeter` on your hardware. |
| Spring Boot 3.5 reached the end of open-source support in June 2026. | A move to Spring Boot 4 is planned. |
| Platform audit entries (sign-ins with IP addresses) are kept indefinitely. | |
