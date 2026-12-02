# Alerts, analytics and retention API

Paths are relative to `/api/v1/organizations/{orgId}` and need a bearer token.

## Alerts

Under `/alerts`. Reading needs `incident.read` (every role); changing needs `alert.manage` (owner and admin).

### Rules

| Method and path | Returns |
|---|---|
| `GET /alerts/rules` | Every rule, with its measure's label and unit, scope names, channels, how many alerts are `firing`, and `lastEvaluatedAt` |
| `GET /alerts/rules/{id}` | One rule |
| `POST /alerts/rules` | `201` with the new rule. Audited. |
| `PUT /alerts/rules/{id}` | The updated rule. Audited. |
| `DELETE /alerts/rules/{id}` | `204`. Audited. |

The rule body:

```json
{
  "name": "Payment errors above 5%",
  "description": null,
  "metric": "error_rate",
  "operator": "gt",
  "threshold": 5,
  "windowSeconds": 300,
  "minRequests": 20,
  "serviceId": "…",
  "projectId": null,
  "severity": "high",
  "channelIds": [ "…" ],
  "sloId": null,
  "enabled": true,
  "notifyOnResolve": true
}
```

| Field | Values |
|---|---|
| `metric` and the unit of `threshold` | `error_rate` (% of requests answered 5xx), `availability` (% not 5xx), `p95_latency`, `p99_latency`, `avg_latency` (ms), `request_rate` (requests per second), `db_duration` (database p95, ms), `service_unavailable` (no requests at all from a service that has sent data before; no threshold), `incident_opened` (an incident at or above `severity`; no threshold or window), `slo_burn_rate` (×; needs `sloId`, see [Service levels and errors](api-reliability.md#burn-rate-alert-rules)) |
| `operator` | `gt`, `gte`, `lt`, `lte` |
| `windowSeconds` | Whole minutes from 60 to 86,400 (default 300) |
| `minRequests` | 0 to 1,000,000, default 20. Below it, rate and latency rules don't judge, and keep their current state. |
| Scope | `serviceId`, or `projectId`, or neither for every active service. Each service is judged separately. |
| `severity` | Required: `critical`, `high`, `medium` or `low` |
| `name` | 2–160 characters, required; `description` up to 1,000 |

Errors: `400 INVALID_METRIC`, `INVALID_OPERATOR`, `INVALID_THRESHOLD` (such as a percentage over 100), `INVALID_WINDOW`, `INVALID_SEVERITY`, `INVALID_MIN_REQUESTS`, `CHANNEL_NOT_FOUND`; `404 RULE_NOT_FOUND`.

### Channels

| Method and path | Body | Returns |
|---|---|---|
| `GET /alerts/channels` | | Channels. `target` shows the email address, or for webhooks and Slack only `scheme://host/…`, because paths often contain secrets. Also the last delivery time and status, and the number of rules using it. |
| `POST /alerts/channels` | `{name, type, target}` | `201`. `type` is `email`, `webhook` or `slack`. |
| `PATCH /alerts/channels/{id}` | `{name?, target?, enabled?}` | The channel |
| `DELETE /alerts/channels/{id}` | | `204` |
| `POST /alerts/channels/{id}/test` | | The delivery record: `status` (`sent` or `failed`) and `error`. `429` after 10 tests per hour per organization. |

Webhook and Slack targets must be `https://` URLs without a user name or password. Errors: `400 INVALID_TYPE`, `INVALID_TARGET`, `INVALID_NAME`; `409 CHANNEL_NAME_TAKEN`.

### History and status

| Method and path | Returns |
|---|---|
| `GET /alerts/events?from&to&state&ruleId&serviceId&cursor&limit` | Alerts, newest first: rule, service or incident, state, severity, observed value, threshold, message, start, latest value and resolution times, and every delivery (`channelName`, `kind` firing or resolved, `status`, `attempts`, `error`). `state` is `firing`, `resolved` or `all`. |
| `GET /alerts/notifications?limit` | The latest deliveries, including tests |
| `GET /alerts/status` | Evaluator health: enabled, last run, last success for your organization, and a generic error when your rules couldn't be evaluated |

The webhook payload is described in [Alerts](../product/alerts.md#what-notifications-say).

## Analytics

Under `/analytics`, permission `analytics.read` (every role). Same `from`, `to` and `step` rules as monitoring.

| Method and path | Returns |
|---|---|
| `GET /analytics/traffic?from&to&step&projectId` | One organization-wide series of all active services (or one project): requests, requests per second, server and client errors, error rate, average, p50, p95, p99 |
| `GET /analytics/endpoints?from&to&projectId&sort&limit` | Endpoints across every service, ranked. `sort`: `requests`, `errors`, `error_rate`, `p95`, `p99`, `avg`, `route`. Default limit 10. |
| `GET /analytics/incidents?from&to&step` | Incidents in the period: opened, automatic, resolved, active now, by severity; time to acknowledge and to resolve (average and median seconds, with counts); opened and resolved per step; the services most involved; anomalies by metric; the most common leading root-cause hypotheses; the alert rules that fired most, with average firing time |
| `GET /analytics/reliability?from&to&projectId` | Per service: requests, availability (`null` without traffic), error rate, p95, incidents and anomalies. Least available first. |

## Retention

Under `/retention`. Reading needs `telemetry.read`; changing needs `org.manage` (owner).

| Method and path | Returns |
|---|---|
| `GET /retention?usage=true` | Per data type: `dataType`, `label`, effective `retentionDays`, `defaultDays`, `custom`. With `usage=true`, also the stored `rows` (counted up to 1,000,000; `rowsCapped`) and the `oldest` record. |
| `PUT /retention/{dataType}` | `{retentionDays}`, 1 to 3,650. Audited. |
| `DELETE /retention/{dataType}` | Back to the server default. Audited. |
| `GET /retention/status` | Cleanup job: enabled, last run, last success for your organization, and a generic error if your data couldn't be cleaned |

| `dataType` | Default |
|---|---|
| `application_logs`, `distributed_traces`, `database_operations`, `telemetry_events` | `PULSEOPS_RETENTION_RAW_DAYS` (7) |
| `api_metrics`, `metric_points` | `PULSEOPS_RETENTION_METRICS_DAYS` (30) |
| `anomalies` (ended, not linked to an incident), `alert_history` (resolved alerts and their deliveries) | `PULSEOPS_RETENTION_INTELLIGENCE_DAYS` (365) |

Errors: `400 INVALID_DATA_TYPE`, `INVALID_RETENTION`.

The cleanup job runs hourly, one organization at a time, deleting at most 5,000 rows per statement. Incidents, their timelines and comments, and anomalies linked to incidents are never deleted by retention.
