# Incidents and anomalies API

Anomalies found by detection, incidents, and root-cause analysis. Paths are relative to `/api/v1/organizations/{orgId}` and need a bearer token. Reading needs `incident.read` (every role); changing needs `incident.manage` (owner, admin, member).

## Anomalies

| Method and path | Permission | Returns |
|---|---|---|
| `GET /anomalies?from&to&status&serviceId&minSeverity&cursor&limit` | `incident.read` | Anomalies active in the window, newest first, with cursors |
| `GET /anomalies/{id}` | `incident.read` | One anomaly |
| `POST /anomalies/{id}/dismiss` | `incident.manage` | Marks an active anomaly as not a problem. Audited. `409 ANOMALY_NOT_ACTIVE` if it has ended. |
| `GET /anomalies/detection-status` | `incident.read` | Detection health for **your** organization: `enabled`, `lastRunAt`, `lastSuccessAt`, `lastError`, services and series checked, series skipped with counts per reason, findings |

`status`: `active` (default: `open` and `linked`), `open`, `linked`, `resolved`, `dismissed` or `all`. `minSeverity`: `low` to `critical`.

```json
{
  "id": "…", "serviceId": "…", "serviceName": "payment-service", "projectId": "…",
  "metric": "response_latency", "scope": "service", "type": "spike",
  "severity": "high", "observed": 2475.0, "expected": 286.0, "score": 41.2,
  "reason": "p95 latency 2,475 ms is far above its usual 286 ms (8.7x)",
  "detectedAt": "…", "lastSeenAt": "…", "windowStart": "…", "windowEnd": "…",
  "occurrences": 7, "status": "linked", "resolvedAt": null,
  "evidence": { "detector": "robust-zscore-v1", "spread": 21.4, "baselinePoints": 150,
                "evaluationMinutes": 5, "sensitivity": "medium" }
}
```

The list returns `{window, anomalies: [...], nextCursor}`.

`metric` is `request_rate`, `response_latency`, `error_rate`, `db_duration` or `connection_utilization`; `scope` is `service` or an endpoint such as `GET /api/orders/{id}`; `type` is `spike` or `drop`. There is at most one active anomaly per service, metric and scope; it is updated while the change continues and resolved after 10 minutes without recurrence.

## Incidents

| Method and path | Permission | Returns |
|---|---|---|
| `GET /incidents?from&to&status&minSeverity&projectId&serviceId&cursor&limit` | `incident.read` | Incidents active at any time in the window, newest first |
| `POST /incidents` | `incident.manage` | `{projectId, serviceId?, title, summary?, severity}` creates a manual incident. `201` with the detail. `404 PROJECT_NOT_FOUND`; `400 SERVICE_NOT_IN_PROJECT`, `INVALID_SEVERITY` |
| `GET /incidents/{id}` | `incident.read` | The detail (below) |
| `PATCH /incidents/{id}` | `incident.manage` | `{status?, severity?, assigneeId?, unassign?, title?, summary?, resolutionNotes?}`. Each change adds a timeline event and is audited. `400 ASSIGNEE_NOT_MEMBER`; `409 INVALID_TRANSITION` |
| `POST /incidents/{id}/comments` | `incident.manage` | `{body}`. `201` with the comment. |
| `DELETE /incidents/{id}/comments/{commentId}` | `incident.manage` | `204`. Only your own comments (`404 COMMENT_NOT_FOUND` otherwise). The timeline keeps a *comment deleted* entry. |

`status` filter: `active` (default: open, investigating and acknowledged), one status, or `all`. `serviceId` matches the incident's service or any linked anomaly's service.

### The detail

| Field | Contains |
|---|---|
| `incident` | Title, summary, severity, status, source (`automatic` or `manual`), detected, acknowledged, resolved and closed times, assignee, creator, resolution notes |
| `affectedServices` | Names of the affected services |
| `anomalies` | Linked anomalies |
| `timeline` | Created, anomaly linked, anomalies recovered, status and severity changes, assignment, edits, comments. An actor of `null` means PulseOps did it. |
| `comments` | |
| `evidence` | `{from, to, logs, slowestTraces, errorTraces, slowestQueries}` for the incident's period (from 5 minutes before the first anomaly until resolution or now): up to 50 warning and error logs, the 10 slowest and 10 failing traces, and the 10 statements with the highest p95 |

### Status changes

| From | Allowed to |
|---|---|
| `open` | `investigating`, `acknowledged`, `resolved` |
| `investigating` | `acknowledged`, `resolved` |
| `acknowledged` | `investigating`, `resolved` |
| `resolved` | `open` (reopen; clears the resolution), `closed` |
| `closed` | nothing: final |

Anything else returns `409 INVALID_TRANSITION`. Acknowledged, resolved and closed times are set by the transitions.

### Automatic incidents

After each detection run, new anomalies of a project join that project's active automatic incident, or open a new one when there are at least two of them or one is high or critical. Severity follows the worst linked anomaly. The title and summary are regenerated until someone changes the incident. When every linked anomaly has ended, an incident that is still `open` is resolved with the note *Automatically resolved: all related anomalies recovered.*

## Root cause analysis

| Method and path | Permission | Returns |
|---|---|---|
| `GET /incidents/{id}/analysis` | `incident.read` | The stored analysis |
| `POST /incidents/{id}/analysis` | `incident.manage` | Analyses again with the latest data and replaces the stored result. Audited. |

```json
{
  "incidentId": "…",
  "analyzedAt": "…",
  "period":   { "from": "…", "to": "…" },
  "baseline": { "from": "…", "to": "…" },
  "hypotheses": [
    {
      "code": "recent_deployment",
      "title": "…",
      "summary": "…",
      "confidence": 0.82, "confidenceLabel": "likely",
      "serviceName": "payment-service",
      "observations": [ "…" ], "against": [ "…" ], "steps": [ "…" ],
      "traceIds": [ "…" ], "operation": null, "logMessage": null, "dependency": null,
      "version": "2.5.0", "previousVersion": "2.4.3", "commitSha": "a1b2c3d4"
    }
  ],
  "similarIncidents": [
    { "incidentId": "…", "title": "…", "severity": "high", "status": "closed", "resolvedAt": "…",
      "similarity": 0.41, "sharedTerms": [ "payment", "timeout" ], "resolutionNotes": "…" }
  ],
  "note": "Hypotheses are ranked by how much of the telemetry supports them. None is confirmed: check the evidence before acting."
}
```

`version`, `previousVersion` and `commitSha` are filled for deployment hypotheses only.

`analyzedAt` is `null` until the first run. Hypotheses are ordered best first, at most four, each with `confidence` from 0 to 0.9. The rule codes and their weights are in [Root-cause rules](rca-rules.md). Automatic incidents are analysed when they open and again when they gain anomalies (at most every five minutes).
