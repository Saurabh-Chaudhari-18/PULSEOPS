# Release notes

What changed, newest first. Upgrading is always "back up, pull, rebuild": see [Backups and upgrades](../self-hosting/backups-and-upgrades.md). Database migrations run automatically on start.

## December 2026

### Documentation (2 December)

- This documentation site: every feature, workflow, setting and API, in one searchable page that opens straight from disk. Built from Markdown with `python scripts/build_docs.py`.
- The demo-data script now checks that PulseOps is reachable before it starts, and gives a clear message when it isn't.

### Demo data (1 December)

- `scripts/demo_data.py` fills an installation with three applications and seven services, 150 minutes of realistic history and 30 live minutes with three incidents: a bad deployment, a supplier outage and a traffic drop. Running it again continues where it stopped. See [Demo data](../get-started/demo-data.md).

### Web app improvements (1 December)

- **Quick search**: press <kbd>Ctrl</kbd> + <kbd>K</kbd> or <kbd>/</kbd> to jump to any screen.
- **Live counts** in the sidebar for active incidents and open anomalies, refreshed every minute.
- **Signing out in one tab signs out every tab**, and the cached data of the previous user is cleared when someone else signs in.
- Screens load on first use, so the first page appears faster. A screen from an outdated version offers a reload instead of failing.
- A startup screen, a skip-to-content link, a progress bar on navigation and an offline notice.
- The sidebar fits short windows without scrolling.

### Fixes (1 December)

- The backend could fail to start because a background-job component had two constructors. Fixed, and a test now checks every component.

## November 2026

### Security audit (30 November)

- Background-job status endpoints now show only your own organization's figures and errors.
- A failure caused by one organization's data no longer stops background jobs for the others.
- Hardened input handling: every pattern applied to telemetry runs in linear time on bounded input; password-reset tokens travel in the URL fragment; more secret patterns are redacted; sensitive actions have their own rate limits.

### Deployments and dependency map (30 November)

- **Deployments**: versions detected from `service.version`, announced by CI/CD pipelines, or recorded by hand. Shown as markers on charts, and used by root-cause analysis. See [Deployments](../product/deployments.md).
- **Dependency map**: services, databases, queues and external systems, with calls, errors and latency on each edge. See [Dependency map](../product/dependency-map.md).
- Background jobs take a lease, so several backend instances can share one database.

### Version 1.0 (20–30 November)

The first complete release, built in phases:

| Area | What arrived |
|---|---|
| Foundation | Database schema with row-level security; accounts, email verification, sessions; organizations, roles and the audit log |
| Applications | Applications, services, integration keys with rotation and expiry, guided connection |
| Ingestion | REST events; OpenTelemetry OTLP/HTTP for traces, logs and metrics; redaction of secrets |
| Monitoring | API and service monitoring, database monitoring, logs and traces |
| Intelligence | Anomaly detection (ML service), incidents, root-cause analysis with similar incidents |
| Alerting | Rules, email, Slack and webhook channels, history and retries |
| Analytics | Organization-wide traffic, endpoint ranking, incident statistics, reliability |
| Operations | Retention, web API limits and security headers, Docker Compose deployment, CI |
| Web app | Every screen, with charts that never draw missing data as zero and always offer a table |
