# Error codes

Every error response carries a stable `code`. This page lists them by area, with the HTTP status and what to do. The response format is in [API overview](api-overview.md#errors).

## General

| Status | Code | Meaning |
|---|---|---|
| 400 | `VALIDATION_FAILED` | A field is missing or invalid; `fieldErrors` names each one |
| 400 | `MALFORMED_REQUEST` | The body couldn't be read: invalid JSON, a wrong type |
| 401 | `UNAUTHENTICATED` | No valid access token. Sign in, or refresh the token. |
| 401 | `SESSION_MISSING` | No active session |
| 403 | `FORBIDDEN` | Access denied |
| 403 | `MISSING_PERMISSION` | Your role lacks the permission; the message names it |
| 404 | `NOT_FOUND` | No such endpoint or resource |
| 404 | `ORGANIZATION_NOT_FOUND` | No such organization, or you're not a member |
| 405 | `METHOD_NOT_ALLOWED` | Wrong HTTP method for this path |
| 409 | `CONFLICT` | The change conflicts with existing data |
| 413 | `PAYLOAD_TOO_LARGE` | Body over the limit |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Wrong `Content-Type` |
| 429 | `RATE_LIMITED` | Too many requests; wait for `Retry-After` |
| 500 | `INTERNAL_ERROR` | An unexpected error. Details are only in the server log. |

## Accounts and sessions

| Status | Code | Meaning |
|---|---|---|
| 400 | `WEAK_PASSWORD` | Too short, too common, the same as the email, or repetitive |
| 400 | `PASSWORD_TOO_LONG` | Over 72 bytes |
| 400 | `PASSWORD_UNCHANGED` | The new password equals the current one |
| 400 | `INVALID_CURRENT_PASSWORD` | The current password is wrong |
| 400 | `INVALID_OR_EXPIRED_TOKEN` | A verification or reset link is wrong, used or expired. Request a new one. |
| 401 | `INVALID_CREDENTIALS` | Wrong email or password |
| 401 | `SESSION_INVALID` | The refresh cookie is missing, unknown or expired. Sign in again. |
| 401 | `SESSION_REVOKED` | An old refresh token was reused; every session was ended. Sign in again. |
| 403 | `EMAIL_NOT_VERIFIED` | Verify the email address first |
| 403 | `ACCOUNT_DISABLED` | The account is disabled |
| 403 | `CSRF_CHECK_FAILED` | `X-PulseOps-Client: web` header missing on refresh or logout |
| 409 | `EMAIL_IN_USE` | An account with this email exists (only when verification is off) |

## Organizations and members

| Status | Code | Meaning |
|---|---|---|
| 400 | `CONFIRMATION_MISMATCH` | The typed name or slug doesn't match |
| 400 | `UNKNOWN_ROLE` | Role must be `OWNER`, `ADMIN`, `MEMBER` or `VIEWER` |
| 403 | `OWNER_REQUIRED` | Only an owner can grant, change or remove the owner role |
| 404 | `USER_NOT_FOUND` | No account with that email; the person must register first |
| 404 | `MEMBER_NOT_FOUND` | No such member |
| 409 | `ALREADY_MEMBER` | Already in the organization |
| 409 | `LAST_OWNER` | The last owner can't be removed, demoted or leave |

## Applications, services and keys

| Status | Code | Meaning |
|---|---|---|
| 400 | `SERVICE_NOT_IN_PROJECT` | The service belongs to another application |
| 400 | `INVALID_EXPIRY` | Key expiry must be 1 to 365 days |
| 400 | `INVALID_GRACE_PERIOD` | Rotation grace period must be 0 to 72 hours |
| 404 | `PROJECT_NOT_FOUND`, `SERVICE_NOT_FOUND`, `CREDENTIAL_NOT_FOUND` | No such item in this organization |
| 409 | `PROJECT_NAME_TAKEN`, `SERVICE_NAME_TAKEN` | The name is in use |
| 409 | `PROJECT_ARCHIVED` | The application is archived; restore it first |
| 409 | `CREDENTIAL_NOT_ACTIVE` | Only an active key can be rotated |

## Ingestion

| Status | Code | Meaning | Retry? |
|---|---|---|---|
| 400 | `VALIDATION_FAILED` | An event is invalid; nothing from the batch was stored | No |
| 400 | `MALFORMED_JSON`, `EMPTY_BODY` | The body isn't valid JSON, or is empty | No |
| 400 | `MALFORMED_PROTOBUF`, `MALFORMED_GZIP` | The OTLP body can't be decoded | No |
| 400 | `SERVICE_REQUIRED` | A project-wide key, but no service named | No |
| 401 | `INVALID_CREDENTIAL` | Unknown key, or none sent | No |
| 401 | `CREDENTIAL_REVOKED`, `CREDENTIAL_EXPIRED` | The key can't be used any more | No |
| 403 | `SERVICE_SCOPE_MISMATCH` | A service-scoped key named another service | No |
| 403 | `PROJECT_ARCHIVED`, `PROJECT_UNAVAILABLE` | The key's application is archived or gone | No |
| 403 | `SERVICE_ARCHIVED`, `SERVICE_UNAVAILABLE` | The service is archived or gone | No |
| 403 | `INGESTION_DISABLED` | Ingestion is turned off for the service | No |
| 404 | `UNKNOWN_SERVICE` | No such service in the key's application | No |
| 413 | `PAYLOAD_TOO_LARGE` | Over the size limit | Smaller batches |
| 415 | `UNSUPPORTED_MEDIA_TYPE`, `UNSUPPORTED_ENCODING` | Wrong content type (OTLP must be protobuf) or compression | No |
| 429 | `RATE_LIMITED` | Over 600 batches a minute for this key | After `Retry-After` |
| 503 | `INGEST_BUSY` | The processing queue is full | After `Retry-After` |

## Telemetry queries

| Status | Code | Meaning |
|---|---|---|
| 400 | `INVALID_TIME_RANGE`, `INVALID_RANGE`, `INVALID_TIME` | `from` after `to`, a range too long, `to` too far in the future, or a time that isn't ISO 8601 |
| 400 | `INVALID_SORT` | Unknown sort order |
| 400 | `INVALID_LEVEL` | Unknown log level |
| 400 | `INVALID_TRACE_ID` | Not 32 hexadecimal characters |
| 400 | `INVALID_CURSOR` | The cursor is damaged or from another list |
| 400 | `INVALID_DURATION` | A negative or too-large duration filter |
| 400 | `INVALID_METHOD`, `METHOD_REQUIRED` | Endpoint filter needs a valid HTTP method with the route |
| 400 | `QUERY_TOO_LONG` | Search text over 200 characters |
| 404 | `TRACE_NOT_FOUND` | No such trace in this organization |
| 404 | `DEPLOYMENT_NOT_FOUND` | No such deployment |

## Service levels and errors

| Status | Code | Meaning |
|---|---|---|
| 400 | `INVALID_OBJECTIVE` | `objective` must be `availability` or `latency` |
| 400 | `INVALID_TARGET` | The target must be 50 to 99.999 with at most three decimals |
| 400 | `INVALID_THRESHOLD` | A latency threshold must be one of the listed bucket bounds; a burn rate above 0 and at most 1000 |
| 400 | `INVALID_WINDOW` | SLO windows are 7, 14, 28 or 30 days |
| 400 | `INVALID_ENDPOINT` | Give both method and route (route starting with `/`), or neither |
| 400 | `INVALID_NAME`, `INVALID_DESCRIPTION`, `SERVICE_REQUIRED` | A required SLO field is missing or invalid |
| 400 | `SLO_REQUIRED` | A burn-rate alert rule needs `sloId` |
| 404 | `SLO_NOT_FOUND`, `ISSUE_NOT_FOUND` | No such SLO or error issue in this organization |
| 409 | `SLO_NAME_TAKEN` | Another SLO has this name |

## Replay

| Status | Code | Meaning |
|---|---|---|
| 400 | `INVALID_PERIOD` | Give `from` and `to`, with `from` before `to` and in the past |
| 400 | `PERIOD_TOO_SHORT`, `PERIOD_TOO_LONG` | A replay covers 15 minutes to 72 hours |
| 400 | `INVALID_SENSITIVITY` | Sensitivity is `low`, `medium` or `high` |
| 400 | `NO_DATA` | No requests or database calls were stored in that period for what you chose |
| 400 | `SERVICE_NOT_IN_PROJECT` | The service belongs to another application than the one given |
| 404 | `REPLAY_NOT_FOUND`, `PROJECT_NOT_FOUND` | No such replay or application in this organization |
| 409 | `REPLAY_RUNNING` | A replay is already queued or running (one at a time per organization), or you tried to delete one that has not finished |

## Incidents and anomalies

| Status | Code | Meaning |
|---|---|---|
| 400 | `INVALID_STATUS`, `INVALID_SEVERITY` | Unknown status or severity |
| 400 | `ASSIGNEE_NOT_MEMBER` | The assignee must be an active member |
| 404 | `INCIDENT_NOT_FOUND`, `ANOMALY_NOT_FOUND`, `COMMENT_NOT_FOUND` | No such item (comments: or not yours) |
| 409 | `INVALID_TRANSITION` | That status change isn't allowed from the current status |
| 409 | `ANOMALY_NOT_ACTIVE` | Only an active anomaly can be dismissed |

## Alerts and retention

| Status | Code | Meaning |
|---|---|---|
| 400 | `INVALID_METRIC`, `INVALID_OPERATOR`, `INVALID_THRESHOLD`, `INVALID_WINDOW`, `INVALID_MIN_REQUESTS` | A rule field is invalid |
| 400 | `INVALID_TYPE`, `INVALID_TARGET`, `INVALID_NAME` | A channel field is invalid; `https://` is required for webhooks and Slack |
| 400 | `INVALID_STATE` | History filter must be `firing`, `resolved` or `all` |
| 400 | `CHANNEL_NOT_FOUND` | A rule refers to an unknown channel |
| 400 | `INVALID_DATA_TYPE`, `INVALID_RETENTION` | Unknown data type, or days outside 1–3,650 |
| 404 | `RULE_NOT_FOUND` | No such rule |
| 409 | `CHANNEL_NAME_TAKEN` | The channel name is in use |
| 429 | `RATE_LIMITED` | More than 10 test notifications in an hour |
