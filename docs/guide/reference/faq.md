# Frequently asked questions

## General

**What does PulseOps cost?**
Nothing. It's self-hosted and built only on free, open-source components: Spring Boot, PostgreSQL, FastAPI, React. You pay only for the machine it runs on.

**How is it different from a metrics dashboard?**
Dashboards show numbers and wait for someone to notice. PulseOps learns each service's normal behaviour, notices when it changes, groups related changes into an incident, and suggests a likely cause with the evidence, so you start from "probably the 2.5.0 deploy of payment-service, here's the slow query" instead of a wall of charts.

**Do I need to change my code?**
Not for JVM services: the OpenTelemetry Java agent needs only a startup flag. Most other languages have OpenTelemetry auto-instrumentation that needs only configuration. See [Sending data](../send-data/how-ingestion-works.md).

**Which languages are supported?**
Any language with an OpenTelemetry SDK that can export OTLP over HTTP with protobuf, which covers Java, Node.js, Python, Go, .NET, Ruby, PHP, Rust and more. For anything else, there's the [REST API](../send-data/rest-api.md).

**Can it run on a laptop?**
Yes. The whole stack is limited to about 1.8 GB of memory and is designed for an 8 GB machine.

## Data

**Where is my data stored?**
In the PostgreSQL database of your own installation. Nothing is sent anywhere else. The ML service receives only numeric series, never raw telemetry, and stores nothing.

**Can PulseOps see passwords or card numbers in my telemetry?**
It removes them before storing: secret-named attributes, tokens, keys, passwords in URLs and card numbers are redacted, and SQL values are stripped. It can't recognise personal data like names or email addresses in your own log messages. See [Data privacy](../send-data/privacy.md).

**How long is data kept?**
By default, raw telemetry 7 days, per-minute metrics 30 days, ended anomalies and alert history 365 days. Incidents are kept. Owners can change each period. See [Data retention](../admin/data-retention.md).

**Can two organizations on one installation see each other's data?**
No. Every request checks membership, and PostgreSQL row-level security blocks cross-organization reads and writes in the database itself.

## Detection and incidents

**Why did detection not find my problem?**
The most common reasons: the series has less than 30 minutes of history; the change was too small to matter by the [minimums](detection-rules.md); there was too little traffic; or the ML service isn't running. The Anomalies screen says how many series were checked and why some weren't.

**Why do I get anomalies every morning?**
Detection also compares with the same time yesterday and a week ago, and stays quiet when both say this is normal. A service with less than a week of data doesn't have that history yet, so its morning ramp-up can look like a spike. Dismiss them for now, or lower the sensitivity.

**What is an SLO, and do I need one?**
A service level objective is a promise such as "99.9% of checkout requests succeed over 30 days"; the 0.1% allowed to fail is the error budget. You don't need one to use PulseOps, but one SLO with burn-rate alerts on your most important journey usually replaces several noisy threshold alerts. See [Service levels](../product/service-levels.md).

**How does PulseOps decide two errors are the same issue?**
By the exception type and the top three application stack frames (line numbers ignored), or, for a plain error line, by the logger and the message with numbers and ids removed. See [Errors](../product/errors.md#how-errors-are-grouped).

**Can I run detection on data that's already stored?**
Yes: **Insights → Replay** runs detection again over any past period from 15 minutes to 72 hours, minute by minute, and shows the anomalies and incidents it would have reported, with their likely causes. Nobody is notified and live data doesn't change. See [Replay](../product/replay.md).

**Can I trust the root cause?**
Treat it as a well-informed lead, not a verdict. Each hypothesis shows the measured facts behind it and what argues against it, and confidence never exceeds 0.9. Check the evidence before acting.

**Why was my incident resolved without anyone doing anything?**
When every anomaly in an incident that's still **Open** recovers, PulseOps resolves it automatically. Incidents someone has acknowledged or is investigating are left alone.

## Alerts

**Can I page someone?**
Yes, through a webhook channel to your paging tool, or Slack. Email works too if SMTP is set up.

**Why did my alert take two minutes to fire?**
Rules are evaluated once a minute on whole minutes of data, so an alert fires up to about two minutes after the condition starts.

**Can I get SMS or phone calls?**
Not directly. Point a webhook channel at a service that sends them.

## Administration

**How do I delete an organization or a service?**
Through the API: `DELETE /organizations/{orgId}` and `DELETE /organizations/{orgId}/services/{serviceId}`. The web app offers archiving for services and applications, which keeps their history, and deletion for applications.

**How do I invite someone who has no account?**
They register first, then you add them. Email invitations aren't available yet.

**Can I use single sign-on (SSO)?**
Not yet. Accounts use email and password.

**I lost an integration key. Can I see it again?**
No: only a hash is stored. Create a new key and revoke the old one.

## Self-hosting

**Do I need Kafka, Elasticsearch or Redis?**
No. PostgreSQL is the only data store.

**Can I run several backend instances?**
Yes; background jobs run on one instance at a time. Rate limits are counted per instance. See [Sizing and scaling](../self-hosting/scaling.md).

**How do I upgrade?**
Back up, `git pull`, `docker compose up -d --build`. Migrations run automatically. See [Backups and upgrades](../self-hosting/backups-and-upgrades.md).
