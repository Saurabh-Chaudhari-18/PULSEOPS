# Glossary

The words PulseOps uses, in alphabetical order.

**Acknowledge.** Mark an incident as seen and owned. Records the time to acknowledge.

**Agent (Java agent).** The OpenTelemetry Java agent: a JAR added at startup with `-javaagent` that instruments a JVM application without code changes.

**Alert.** One episode of an alert rule's condition being true, from when it starts *firing* until it *recovers*.

**Alert channel.** Where notifications go: an email address, a Slack incoming webhook, or a webhook URL.

**Alert rule.** A condition on a measure (such as *server error rate above 5% over 5 minutes*) or on incidents opening, with the channels to notify.

**Anomaly.** A measurement that moved far from its own recent baseline and stayed there, found by anomaly detection.

**Application.** A group of services that make up one product. Called a *project* in the API and on the projects screen.

**Archive.** Take an application or service out of use without deleting it: it stops accepting data, and its history stays.

**Attribute.** A key and value attached to a span, log, metric or resource, such as `http.route = /orders/{id}`.

**Audit log.** The append-only record of who changed what in an organization.

**Availability.** The share of requests not answered with a 5xx status.

**Burn rate.** How many times faster than allowed an SLO spends its error budget. 1× uses it up exactly at the end of the window.

**Baseline.** The recent history a measurement is compared with: the previous three hours for anomaly detection; the period just before the incident for root-cause analysis.

**Client error.** A request answered with a 4xx status. Not counted as an error.

**Collector.** The OpenTelemetry Collector: a separate program that receives, processes and forwards telemetry.

**Confidence.** How strongly the evidence supports a root-cause hypothesis, from 0 to 0.9.

**Connected.** A service that has sent data which PulseOps **stored**. *Waiting for data* means a method was chosen but nothing arrived yet.

**Dependency.** Something a service calls: another service, a database, a queue or an external system.

**Dependency map.** The picture of which services call what, built from traces.

**Deployment.** A new version of a service going live: detected from `service.version`, announced by a pipeline, or recorded by hand.

**Dismiss.** Mark an anomaly as not a problem.

**Error budget.** The share of requests an SLO allows to be bad: 100% minus the target.

**Endpoint.** An HTTP method and route template a service handles, such as `GET /orders/{id}`.

**Evidence.** The traces, logs and statements gathered for an incident's period, and the measured facts behind a hypothesis.

**Health.** A service's state on fixed thresholds: Healthy, Warning or Critical, with reasons. Different from anomaly detection.

**Hypothesis.** A possible cause of an incident, ranked by root-cause analysis.

**Incident.** A problem to be handled by people, with a status, owner, timeline and analysis. Opened automatically from anomalies or reported by hand.

**Issue.** A group of error lines with the same fingerprint in one service: the same error from the same place. Resolved, ignored or assigned on the Errors screen.

**Ingestion.** Receiving telemetry. Also the name of the API used for it.

**Integration key.** A secret starting with `po_` that lets an application send data for one service or one application. Not a user credential.

**MAD.** Median absolute deviation: a measure of spread that ignores outliers, used for anomaly baselines.

**Member.** A person in an organization. Also the name of the role for people who work on incidents.

**OTLP.** The OpenTelemetry Protocol. PulseOps accepts OTLP over HTTP with protobuf.

**Organization.** The top level: a company or team. Everything inside one is invisible to others.

**Owner.** The role with full control of an organization.

**p50, p95, p99.** Percentiles: the time under which 50%, 95% or 99% of requests completed.

**Project.** The API's name for an application.

**Project-wide key.** An integration key that can send for any service of its application; the data must name the service.

**Redaction.** Removing secrets from telemetry before storage.

**Regression.** A resolved error issue that happened again; PulseOps reopens it by itself.

**Replay.** Running anomaly detection again over a past period of stored telemetry, minute by minute; its results are kept apart from live data.

**Retention.** How long each kind of data is kept before it's deleted.

**Robust z-score.** How many spreads (MAD-based) a value is from the median. Detection's main score.

**Rollback.** Going back to an earlier version. Detected when an old version returns after more than an hour away.

**Rotate.** Replace an integration key with a new one, keeping the old one working for a grace period.

**Route template.** The pattern of a URL path with identifiers replaced, such as `/orders/{id}`.

**Row-level security (RLS).** A PostgreSQL feature that restricts which rows a query can see. PulseOps uses it to keep organizations apart.

**Server error.** A request answered with a 5xx status.

**Service.** One running program that sends its own telemetry.

**Service-scoped key.** An integration key that can only send for one service.

**Service level objective (SLO).** A promise about reliability as a number, such as 99.9% of requests succeed over 30 days.

**Severity.** How serious an anomaly, incident or alert is: low, medium, high or critical.

**Span.** One step of a trace: a request handled, a call made, a query run.

**Statement shape.** A database statement with every value replaced by `?`.

**Telemetry.** Data a running application sends about itself: traces, logs, metrics.

**Throughput.** Requests per second.

**Timeline.** The ordered history of an incident.

**Trace.** The path of one request through every service it touched, made of spans that share a trace ID.

**Viewer.** The read-only role.
