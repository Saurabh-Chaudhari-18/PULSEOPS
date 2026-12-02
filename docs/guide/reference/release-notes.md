# Release notes

What changed, newest first. Upgrading is always "back up, pull, rebuild": see [Backups and upgrades](../self-hosting/backups-and-upgrades.md). Database migrations run automatically on start.

## December 2026

### Replay and a one-command start (2 December)

- **Replay.** Run anomaly detection again over any past period of stored telemetry, from 15 minutes to 72 hours, for everything, one application or one service, at the sensitivity you choose. It shows the anomalies and incidents detection would have reported, minute by minute, with a root-cause analysis for each incident. Nobody is notified and live data doesn't change. See [Replay](../product/replay.md).
- **Demo incidents at once.** `demo_data.py --past-incidents` loads the three demo incidents as past data in under a minute, ready to replay.
- **One command to start on Windows.** `scripts\start-dev.ps1` starts the database container, the ML service and the web app in their own windows and waits for the backend; `-Stop` stops them. See [Development](../self-hosting/development.md).
- The database check in CI now fails for any table with tenant data that does not enforce row-level security.
- Upgrading applies one database migration (V20) automatically. The backend and the ML service from this release work together as before.

### Service levels, error tracking and daily patterns (2 December)

- **Service levels.** Set objectives such as *99.9% of checkout requests succeed over 30 days* or *95% of order pages load within 1 s*, per service or per endpoint. Each shows the error budget left, burn rates, how long the budget lasts and a burn-down chart. See [Service levels](../product/service-levels.md).
- **Burn-rate alerts.** A new alert measure, *SLO burn rate*, judged over the window and a twelfth of it; one click adds the recommended fast-burn and slow-burn pair.
- **Error tracking.** Every exception and error line is grouped into issues by type and application stack frames. Issues show trends, the versions they appeared in, new and regressed issues, and recent occurrences linked to traces; resolve, ignore, reopen and assign them. See [Errors](../product/errors.md).
- **Daily and weekly patterns.** Detection also compares with the same time yesterday and a week ago, and stays quiet when both say a change is normal for this time of day. See [Detection rules](detection-rules.md#daily-and-weekly-patterns).
- Retention covers hourly error counts (30 days) and error issues not seen for a year.
- The demo data creates three SLOs, one with burn-rate alerts.
- Upgrading applies two database migrations (V18, V19) automatically.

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
