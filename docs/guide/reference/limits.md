# Limits

Every limit in one place. Limits marked *configurable* can be changed by the operator; see [Configuration](../self-hosting/configuration.md).

## Ingestion

| Limit | Value | Configurable |
|---|---|---|
| Request body (OTLP: compressed) | 1 MiB | `PULSEOPS_INGEST_MAX_BYTES` (up to 4 MiB behind the web container) |
| OTLP body after decompression | 16 MiB | |
| Deployment announcement body | 16 KiB | |
| Events per REST batch | 500 | `PULSEOPS_INGEST_MAX_BATCH` |
| Batches per minute per key | 600 | `PULSEOPS_INGEST_RATE_PER_KEY` |
| Batches queued for storage | 200 | `PULSEOPS_INGEST_QUEUE_CAPACITY` |
| Timestamp age | 7 days old to 5 minutes ahead | |
| Deployment time | Within the last 30 days | |
| Metric series per OTLP request | 2,000 | |
| Attributes per OTLP item | 64 | |
| Attributes per REST event | 50 | |
| Attribute key | 128 characters (REST: 100) | |
| Attribute string value | 1,000 characters | |
| Stack trace | 16,000 characters | |
| Log message | 8,000 characters (REST error message: 4,000) | |
| Event name (REST) | 200 characters | |
| Span name (OTLP) | 300 characters | |
| SQL statement shape | 500 characters | |
| Route template | 300 characters, 12 segments | |

## Web API

| Limit | Value | Configurable |
|---|---|---|
| Requests per signed-in user | 600 per minute | `PULSEOPS_API_RATE_PER_USER` |
| Request body | 1 MiB | `PULSEOPS_API_MAX_REQUEST_BYTES` |
| Page size | 100 (default 25) | |
| Telemetry time range | 31 days | |
| Dependency map range | 7 days | |
| Deployment list range | 400 days | |
| Chart points | 1,440 (360 when chosen automatically) | |
| Spans per trace shown | 2,000 | |
| Logs per trace shown | 500 | |
| Log search text | 200 characters | |

## Sign-in and sensitive actions

| Action | Limit |
|---|---|
| Sign in | 30 per 5 minutes per address; 10 per 5 minutes per email |
| Register | 10 per hour per address |
| Verification and reset emails | 10 per hour per address; 3 per hour per email |
| Submitting a verification or reset token | 20 per 10 minutes per address |
| Refreshing a session | 120 per 5 minutes per address |
| Changing your password | 5 per 15 minutes |
| Adding members | 30 per hour per person |
| Test notifications | 10 per hour per organization |

## Accounts and keys

| Item | Value | Configurable |
|---|---|---|
| Password length | 12 characters to 72 bytes | |
| Access token lifetime | 15 minutes | `PULSEOPS_JWT_ACCESS_TTL` |
| Staying signed in | 14 days without use | `PULSEOPS_JWT_REFRESH_TTL` |
| Verification link | 24 hours | `PULSEOPS_VERIFICATION_TOKEN_TTL` |
| Password-reset link | 30 minutes | `PULSEOPS_RESET_TOKEN_TTL` |
| Key expiry | 1–365 days, or never | |
| Rotation grace period | 0–72 hours (24 in the web app) | |

## Detection, analysis and alerts

| Item | Value |
|---|---|
| Baseline history | 180 minutes; at least 30 usable minutes to judge |
| Evaluation window | 5 minutes |
| Services checked | Those that sent data in the last 15 minutes |
| Endpoints checked per service | The 10 busiest |
| Anomaly resolves after | 10 minutes without recurrence |
| Root-cause hypotheses shown | 4 |
| Similar incidents shown | 3, from the last 365 days |
| Alert window | 1 minute to 24 hours |
| Alert delivery attempts | 3 within 24 hours |
| Webhook timeout | 5 seconds (`PULSEOPS_WEBHOOK_TIMEOUT`) |

## Service levels and errors

| Item | Value |
|---|---|
| SLO target | 50% to 99.999% |
| SLO window | 7, 14, 28 or 30 days, and no longer than metrics retention |
| SLO health refresh | At most once a minute per SLO |
| Error issue title, place | 300 characters |
| Error sample message, stack trace | 4,000 and 16,000 characters |
| Recent occurrences shown | 20 |
| Error list range | 31 days; up to 100 issues per page |
| Earlier days compared by detection | Yesterday and 7 days ago, 15 usable minutes each, both must agree |

## Replay

| Item | Value |
|---|---|
| Period | 15 minutes to 72 hours per replay |
| At the same time | One replay queued or running per organization; replays of different organizations take turns |
| Kept | The newest 20 finished replays per organization |
| History per minute | The same as live detection: 180 minutes before each replayed minute, plus yesterday and 7 days ago |

## Retention

| Data | Default | Range |
|---|---|---|
| Raw telemetry | 7 days | 1–3,650 days per organization |
| Metrics | 30 days | 1–3,650 |
| Ended anomalies and alert history | 365 days | 1–3,650 |
