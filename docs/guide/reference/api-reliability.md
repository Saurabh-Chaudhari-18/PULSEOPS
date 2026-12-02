# Service levels and errors API

SLOs and error issues. Paths are relative to `/api/v1/organizations/{orgId}` and need a bearer token.

## Service level objectives

Reading needs `telemetry.read` (every role); creating, changing and deleting need `project.manage` (owner, admin); adding the recommended alerts needs `alert.manage`.

| Method and path | Returns |
|---|---|
| `GET /slos?projectId&serviceId` | `{slos, latencyThresholds, windows}`: every SLO with its current health, and the allowed latency thresholds (ms) and windows (days) |
| `GET /slos/{id}` | `{slo, stepSeconds, series, alertRules}` |
| `POST /slos` | `201` with the detail. Audited `slo.created`. |
| `PUT /slos/{id}` | The detail. Audited `slo.updated`. |
| `DELETE /slos/{id}` | `204`. Its burn-rate rules and their history are deleted with it. Audited `slo.deleted`. |
| `POST /slos/{id}/recommended-alerts` | `{channelIds}`. `201` with the detail: adds a fast-burn and a slow-burn rule. |

### The body

```json
{
  "name": "Checkout availability",
  "description": "Customers can place orders.",
  "serviceId": "…",
  "objective": "availability",
  "targetPercent": 99.9,
  "windowDays": 30,
  "httpMethod": "POST",
  "routeTemplate": "/api/checkout"
}
```

| Field | Rules |
|---|---|
| `name` | 2–160 characters, unique in the organization |
| `objective` | `availability` (good = not 5xx) or `latency` (good = no slower than the threshold) |
| `targetPercent` | 50 to 99.999, at most three decimals |
| `latencyThresholdMs` | Required for latency: one of the `latencyThresholds` (1, 2, 5, 10, 25, 50, 75, 100, 150, 200, 300, 400, 500, 750, 1000, 1500, 2000, 3000, 5000, 7500, 10000, 15000, 30000, 60000) |
| `windowDays` | 7, 14, 28 or 30 |
| `httpMethod`, `routeTemplate` | Both or neither. With both, only that endpoint counts. |

### The health of an SLO

```json
{
  "status": "at_risk",
  "windowStart": "2026-11-02T10:14:00Z", "windowEnd": "2026-12-02T10:14:00Z",
  "dataSince": "2026-11-02T10:14:00Z",
  "validRequests": 1284000, "badRequests": 1020,
  "sli": 0.999206,
  "budgetRemaining": 0.2056, "badRequestsLeft": 264,
  "burnRate1h": 3.1, "burnRate6h": 6.4, "burnRate24h": 2.2,
  "hoursToExhaustion": 23.1
}
```

| Field | Meaning |
|---|---|
| `status` | `healthy`, `at_risk` (under 25% left, or ≥ 14.4× over 1 h, or ≥ 6× over 6 h), `breached` (budget spent), `no_data` |
| `sli` | Share of good requests in the window, 0–1 |
| `budgetRemaining` | 1 untouched, 0 spent, below 0 overspent |
| `badRequestsLeft` | Bad requests the window may still contain |
| `burnRate…` | Times faster than allowed over the last 1, 6 and 24 hours; `null` without requests |
| `hoursToExhaustion` | How long the budget left lasts at the 6-hour rate; `null` when nothing is burning |
| `dataSince` | The oldest data in the window; later than `windowStart` while history builds up |

`series` has one point per hour (7- and 14-day windows) or per 6 hours (28 and 30): `{t, validRequests, badRequests, sli, budgetRemaining}`, where `budgetRemaining` is cumulative from the window's start.

Errors: `400 INVALID_NAME`, `SERVICE_REQUIRED`, `INVALID_OBJECTIVE`, `INVALID_TARGET`, `INVALID_THRESHOLD`, `INVALID_WINDOW`, `INVALID_ENDPOINT`, `INVALID_METHOD`, `INVALID_DESCRIPTION`; `404 SERVICE_NOT_FOUND`, `SLO_NOT_FOUND`; `409 SLO_NAME_TAKEN`.

### Burn-rate alert rules

Create them like any [alert rule](api-alerts-analytics.md#alerts), with `metric: "slo_burn_rate"`, an `sloId`, and a threshold in × (above 0, at most 1000). The SLO decides the service, so `serviceId` and `projectId` are ignored. A rule fires when the burn rate over its window **and** over a twelfth of the window (at least 5 minutes) are both at or above the threshold. Errors: `400 SLO_REQUIRED`; `404 SLO_NOT_FOUND`.

## Error tracking

Reading needs `telemetry.read`; changing an issue needs `incident.manage` (owner, admin, member).

| Method and path | Returns |
|---|---|
| `GET /errors?from&to&serviceId&projectId&status&q&sort&page&size` | Issues that happened in the period |
| `GET /errors/{id}?from&to` | One issue with its hourly series and recent occurrences |
| `PATCH /errors/{id}` | `{status?, assigneeId?, unassign?}`. The updated detail. Audited `error_issue.updated`. |

### The list

| Parameter | Rules |
|---|---|
| `from`, `to` | Default the last 24 hours, at most 31 days; widened to whole hours |
| `status` | `unresolved` (default), `resolved`, `ignored` or `all` |
| `q` | Text in the title, type or place; up to 200 characters |
| `sort` | `last_seen` (default), `events`, `first_seen` |
| `page`, `size` | From 0; `size` up to 100 (default 50) |

```json
{
  "from": "…", "to": "…",
  "totals": { "unresolved": 12, "newIssues": 3, "regressed": 1, "events": 4180 },
  "total": 12, "page": 0, "size": 50,
  "issues": [{
    "id": "…", "serviceId": "…", "serviceName": "payment-service", "projectId": "…", "projectName": "Shop",
    "kind": "exception", "exceptionType": "java.lang.IllegalStateException",
    "title": "IllegalStateException: Card 4111 declined for order 9812",
    "culprit": "com.shop.payment.CardClient.charge",
    "status": "unresolved", "occurrences": 5230, "events": 1204,
    "firstSeenAt": "…", "lastSeenAt": "…", "firstVersion": "2.5.0", "lastVersion": "2.5.1",
    "resolvedAt": null, "regressedAt": null, "regressions": 0, "isNew": true,
    "assigneeId": null, "assigneeName": null,
    "trend": [0, 0, 3, 41, …]
  }]
}
```

`occurrences` counts all time; `events` the period. `trend` is 24 counts across the period. `kind` is `exception` or `log` (a plain error line, grouped by logger and message shape).

### The detail

`{issue, fingerprint, sampleMessage, sampleStackTrace, sampleTraceId, resolvedBy, resolvedByName, from, to, series, occurrences}`. Without `from` and `to`, `series` covers the last 7 days, one point per hour: `{t, occurrences}`. `occurrences` lists the 20 newest raw error lines still kept: `{time, level, message, logger, traceId, spanId}`.

### Triage

| `status` | Effect |
|---|---|
| `resolved` | Records who and when. An occurrence after that reopens the issue as a regression (`regressedAt`, `regressions`). |
| `ignored` | Still counted; never reopens by itself |
| `unresolved` | Reopens it |

`assigneeId` must be an active member; `unassign: true` clears it. Errors: `400 INVALID_STATUS`, `ASSIGNEE_NOT_MEMBER`, `INVALID_SORT`, `INVALID_TIME_RANGE`, `QUERY_TOO_LONG`; `404 ISSUE_NOT_FOUND`.
