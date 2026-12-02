# Data retention

How long each kind of data is kept, and how to change it for your organization.

**Set up → Settings → Data retention** lists each kind of data with how many records are **Stored**, the **Oldest** one, and how long it is kept (**Keep for**). Everyone can see it; only owners can change it.

## What is kept, and for how long

| Data | Default | Group |
|---|---|---|
| Logs | 7 days | Raw data |
| Traces (spans) | 7 days | Raw data |
| Database calls | 7 days | Raw data |
| REST events | 7 days | Raw data |
| API request metrics (per minute) | 30 days | Metrics |
| OpenTelemetry metric points (per minute) | 30 days | Metrics |
| Anomalies that ended and are not part of an incident | 365 days | Intelligence |
| Alert history (resolved alerts and their deliveries) | 365 days | Intelligence |
| Hourly error counts | 30 days | Metrics |
| Error issues not seen for the period (with their counts) | 365 days | Intelligence |

**Never deleted by retention:** incidents, their timelines, comments and analyses, anomalies linked to incidents, alert rules and channels, SLOs, applications, services, keys, members and the audit log.

The defaults come from the server's configuration (`PULSEOPS_RETENTION_RAW_DAYS`, `…_METRICS_DAYS`, `…_INTELLIGENCE_DAYS`; see [Configuration](../self-hosting/configuration.md)).

## Change a period

1. Next to the data type, enter the number of days (1 to 3,650).
2. Select **Save**. The period now reads, for example, *14 days*; a value shown with *(default)* follows the server default.
3. To go back to the server default, select **Use default (7)**.

Changes are recorded in the [audit log](audit-log.md) and apply at the next cleanup.

## How cleanup works

- A cleanup job runs **every hour**, organization by organization, deleting at most 5,000 rows per statement so it never blocks the database for long.
- Data older than the period is deleted; there is no recycle bin.

## Choosing periods

| Consideration | Effect |
|---|---|
| **Disk use** | Raw data (logs and spans) is by far the largest. Shorter periods save the most here |
| **Investigations** | Incident evidence (slowest traces, error logs, slowest statements) is read from raw data. After 7 days, an old incident's evidence lists are empty, though its anomalies, analysis, timeline and notes remain |
| **Trends** | Analytics and long-range charts use per-minute metrics: keep them at least as long as you want to compare (30 days covers month-on-month) |
| **Privacy** | Logs can contain personal data despite redaction. Keep them no longer than you need |

## Related

- [Backups and upgrades](../self-hosting/backups-and-upgrades.md)
- [API reference: retention](../reference/api-alerts-analytics.md#retention)
