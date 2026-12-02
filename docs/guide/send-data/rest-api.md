# REST API

Send telemetry as plain JSON when OpenTelemetry isn't an option: a shell script, a cron job, a serverless function, a device, or a language without an SDK. One HTTP call carries up to 500 events.

## The request

```http
POST /api/v1/ingest/v1/events
X-PulseOps-Key: po_your_key_here
Content-Type: application/json

{
  "service": "order-service",
  "events": [
    { "type": "performance", "name": "GET /orders/{id}", "timestamp": "2026-12-02T10:15:30Z",
      "httpMethod": "GET", "route": "/orders/{id}", "statusCode": 200, "durationMs": 42.5 },
    { "type": "error", "name": "PaymentDeclined", "timestamp": "2026-12-02T10:15:31Z",
      "message": "Card issuer declined", "errorType": "PaymentException" }
  ]
}
```

- `service` names the service. It is **required with a project-wide key** and optional with a service-scoped key (if given, it must be the key's own service). The service must already exist; PulseOps never creates one for you.
- The key can also be sent as `Authorization: Bearer po_…`.
- The body must be uncompressed JSON of at most 1 MiB.

The answer is **202 Accepted** with `{"batchId": "…", "accepted": 2}`. The events are stored a moment later by a background worker.

## Event types

Every event has a `type`, a `name` (1–200 characters) and a `timestamp` (ISO 8601 with a time zone, at most 7 days old and 5 minutes in the future). Everything else depends on the type.

### performance

One handled request or timed operation.

| Field | Rules |
|---|---|
| `durationMs` | Required, 0 to 3,600,000 |
| `httpMethod` | `GET`, `POST`, … |
| `route` | The route template, such as `/orders/{id}` |
| `path` | The raw path, if you don't have a template. PulseOps templates it: `/orders/123` becomes `/orders/{id}`. |
| `statusCode` | 100–599. Only 5xx counts as an error. |

With `route` or `path`, the event becomes an API request and appears in [API monitoring](../product/api-monitoring.md), service charts, detection and alerts, exactly like an OpenTelemetry server span. Without either, it is kept as a timed measurement.

### error

| Field | Rules |
|---|---|
| `message` | Up to 4,000 characters (longer is cut) |
| `errorType` | The exception class or error code |
| `stackTrace` | Up to 16,000 characters |

Each error event is also written as an **ERROR log line**, so it appears in [Logs](../product/logs.md).

### metric, business and custom

| Type | Use for | Extra fields |
|---|---|---|
| `metric` | A number at a moment: queue depth, cache size | `value` (required, a finite number), `unit` |
| `business` | Something that happened in business terms: an order placed, a sign-up | none |
| `custom` | Anything else | none |

> [!NOTE]
> These three types are validated, stored and kept for the raw retention period, but no screen charts them yet. If you want a number on a chart today, send it as an OpenTelemetry metric.

### Fields every event may have

| Field | Rules |
|---|---|
| `attributes` | Up to 50 keys of at most 100 characters. Values are strings (up to 1,000 characters), numbers or booleans. |
| `traceId` | 32 lower-case hexadecimal characters (W3C trace ID), to link the event to a trace |
| `spanId` | 16 lower-case hexadecimal characters |

Attributes whose names suggest a secret (`password`, `token`, `authorization`, …) are stored as `[REDACTED]`. See [Data privacy](privacy.md).

## Examples

**bash**

```bash
curl -s -X POST "$PULSEOPS_URL/api/v1/ingest/v1/events" \
  -H "X-PulseOps-Key: $PULSEOPS_INGEST_KEY" -H "Content-Type: application/json" \
  -d '{"service":"nightly-import","events":[{"type":"performance","name":"import customers",
       "durationMs":84210,"timestamp":"'"$(date -u +%Y-%m-%dT%H:%M:%SZ)"'"}]}'
```

**PowerShell**

```powershell
$body = @{
  service = "nightly-import"
  events  = @(@{ type = "error"; name = "ImportFailed"; message = "Supplier file missing"
                 timestamp = (Get-Date).ToUniversalTime().ToString("o") })
} | ConvertTo-Json -Depth 4
Invoke-RestMethod -Method Post -Uri "$env:PULSEOPS_URL/api/v1/ingest/v1/events" `
  -Headers @{ "X-PulseOps-Key" = $env:PULSEOPS_INGEST_KEY } -ContentType "application/json" -Body $body
```

**Python (standard library only)**

```python
import json, os, time, urllib.request
from datetime import datetime, timezone

def send(events, service="nightly-import", attempts=5):
    body = json.dumps({"service": service, "events": events}).encode()
    for attempt in range(attempts):
        req = urllib.request.Request(
            os.environ["PULSEOPS_URL"] + "/api/v1/ingest/v1/events", data=body, method="POST",
            headers={"X-PulseOps-Key": os.environ["PULSEOPS_INGEST_KEY"],
                     "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                return json.load(resp)                      # {"batchId": ..., "accepted": n}
        except urllib.error.HTTPError as e:
            if e.code not in (429, 503):
                raise                                       # 4xx: fix the data, don't retry
            time.sleep(int(e.headers.get("Retry-After", "5")))
    raise RuntimeError("PulseOps stayed busy")

now = datetime.now(timezone.utc).isoformat()
send([{"type": "performance", "name": "import customers", "durationMs": 84210, "timestamp": now}])
```

## Errors

A batch is accepted or rejected **as a whole**. If one event is invalid, nothing is stored and the response says exactly which field was wrong:

```json
{
  "status": 400, "code": "VALIDATION_FAILED",
  "message": "Telemetry batch rejected",
  "fieldErrors": [ { "field": "events[3].timestamp", "message": "is older than 7 days" } ]
}
```

| Status and code | Meaning | Retry? |
|---|---|---|
| `400 VALIDATION_FAILED`, `MALFORMED_JSON`, `SERVICE_REQUIRED` | The payload is wrong | No, fix it |
| `401 INVALID_CREDENTIAL`, `CREDENTIAL_REVOKED`, `CREDENTIAL_EXPIRED` | The key can't be used | No, use a valid key |
| `403 SERVICE_SCOPE_MISMATCH` | A service-scoped key named another service | No |
| `403 PROJECT_ARCHIVED`, `SERVICE_ARCHIVED`, `INGESTION_DISABLED` | The destination doesn't accept data now | No |
| `404 UNKNOWN_SERVICE` | No such service in the key's application | No |
| `413 PAYLOAD_TOO_LARGE` | Body over 1 MiB | Send smaller batches |
| `415` | Not JSON, or compressed | No |
| `429 RATE_LIMITED` | Over 600 batches a minute for this key | Yes, after `Retry-After` |
| `503 INGEST_BUSY` | The processing queue is full | Yes, after `Retry-After` |

> [!WARNING]
> Never retry after a `202`, and be careful retrying after a timeout: REST events are not de-duplicated, so a batch that was accepted and sent again is stored twice.

## Good habits

- **Batch.** Collect events for a few seconds and send them together; 600 batches a minute of up to 500 events each is far more than one call per event allows.
- **Send UTC timestamps** with a `Z` or an offset. A timestamp without a time zone is rejected.
- **Use route templates**, not raw URLs with IDs in them, so requests group properly.
- **Keep keys in environment variables** or your secret store, never in the script itself.

The full field list is in the [Ingestion API reference](../reference/ingestion-api.md).
