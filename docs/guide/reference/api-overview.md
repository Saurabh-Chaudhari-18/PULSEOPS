# API overview

Everything the web app does, it does through a public REST API. You can use the same API for scripts, reports and integrations. This page covers the conventions that apply to every endpoint; the following pages list the endpoints by area.

## Two APIs, two kinds of credential

| API | For | Authenticates with | Reference |
|---|---|---|---|
| **Web API** | Reading and managing everything a person can see and do | A user's **access token**: `Authorization: Bearer <token>` | This section |
| **Ingestion API** | Sending telemetry and deployment announcements | An **integration key**: `X-PulseOps-Key: po_…` | [Ingestion API](ingestion-api.md) |

The two never mix: an integration key can't read anything, and a user token can't send telemetry.

## Base URL

```text
https://pulseops.example.com/api/v1
```

With the Docker install on your own machine, `http://localhost:8088/api/v1`. All paths below are relative to this base.

## Getting a token

```bash
curl -s -X POST "$BASE/auth/login" -H "Content-Type: application/json" \
  -d '{"email":"you@example.com","password":"…"}'
```

```json
{ "accessToken": "eyJhbGciOi…", "tokenType": "Bearer", "expiresAt": "2026-12-02T10:30:00Z", "user": { … } }
```

Access tokens last **15 minutes**. For a script, sign in at the start; for something long-running, use the refresh flow in [Authentication](api-auth.md). There are no personal API tokens yet, so a script signs in as a person; consider a dedicated account with the **Viewer** role for read-only automation.

## Organization scope

Almost every path starts with `/organizations/{orgId}`. Find your organization IDs with:

```bash
curl -s "$BASE/organizations" -H "Authorization: Bearer $TOKEN"
```

- A **non-member** gets `404 ORGANIZATION_NOT_FOUND`, never 403, so IDs can't be probed.
- A member **without the permission** gets `403 MISSING_PERMISSION`.

The permission each endpoint needs is listed with it; which roles hold which permission is in [Permissions](permissions.md).

## Requests

- JSON bodies with `Content-Type: application/json`, at most 1 MiB.
- Enum values are accepted in any case: `production` and `PRODUCTION` are the same.
- Times are ISO 8601 instants with a time zone: `2026-12-02T10:15:00Z`.
- IDs are UUIDs.

## Time ranges

Read endpoints for telemetry take `from` and `to`:

| Rule | Value |
|---|---|
| Default | The last hour |
| Longest range | 31 days (dependency map: 7 days; deployments: 400 days) |
| `to` | No more than 5 minutes in the future |
| Series `step` | Seconds: 60, 300, 900, 3600, 21600 or 86400. Chosen automatically for at most 360 points unless given (at most 1,440 points). |

Ranges are aligned to whole steps. **Missing data is `null`, never 0**: a minute without requests reports `requests: 0` and a `null` latency, so a chart never shows a fake 0 ms.

## Lists

Two styles, depending on the endpoint:

**Pages** (applications, services, members, audit log): `page` (from 0) and `size` (default 25, at most 100).

```json
{ "content": [ … ], "page": 0, "size": 25, "totalElements": 42, "totalPages": 2 }
```

**Cursors** (logs, traces, anomalies, incidents, alert history): newest first; pass the returned `nextCursor` as `cursor` to get the next page. `nextCursor` is `null` on the last page. Cursor lists stay correct while new data arrives.

## Errors

Every failure has the same shape:

```json
{
  "timestamp": "2026-12-02T10:15:30Z",
  "status": 403,
  "code": "MISSING_PERMISSION",
  "message": "Your role does not grant the 'project.manage' permission",
  "path": "/api/v1/organizations/…/projects",
  "fieldErrors": [ { "field": "email", "message": "must be a well-formed email address" } ]
}
```

- `code` is stable; program against it.
- `message` is safe to show to people.
- `fieldErrors` appears only on `VALIDATION_FAILED`.

Errors never contain stack traces or SQL. The full list is in [Error codes](error-codes.md).

## Limits

| Limit | Value | Error |
|---|---|---|
| Requests per signed-in user | 600 per minute | `429 RATE_LIMITED`, `Retry-After: 60` |
| Request body | 1 MiB | `413 PAYLOAD_TOO_LARGE` |

Sign-in and other sensitive actions have stricter limits; see [Limits](limits.md).

## Health

`GET /actuator/health` on the backend returns `{"status":"UP"}`. It is not passed through the web container, so check it from inside the Docker network (see [Troubleshooting](../self-hosting/troubleshooting.md)).

## Reference pages

:::cards
- [Authentication](api-auth.md) — Register, sign in, refresh, reset passwords, your profile.
- [Organizations and members](api-organizations.md) — Organizations, members, roles, audit log.
- [Applications, services and keys](api-projects.md) — Projects, services, connection status, integration keys.
- [Telemetry](api-telemetry.md) — Monitoring, database, logs, traces, dependency map, deployments.
- [Incidents and anomalies](api-intelligence.md) — Anomalies, incidents, root-cause analysis.
- [Service levels and errors](api-reliability.md) — SLOs, error budgets, error issues and triage.
- [Alerts, analytics and retention](api-alerts-analytics.md) — Rules, channels, history, analytics, retention.
- [Ingestion API](ingestion-api.md) — Sending telemetry and deployments.
:::
