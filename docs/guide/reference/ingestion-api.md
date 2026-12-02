# Ingestion API

The endpoints applications and pipelines use to send data. All of them authenticate with an **integration key**, never a user token. The guides in [Sending data](../send-data/how-ingestion-works.md) explain how to use them; this page is the exact contract.

## Authentication

Send the key in one of two headers:

```http
X-PulseOps-Key: po_…
Authorization: Bearer po_…
```

| Error | Meaning |
|---|---|
| `401 INVALID_CREDENTIAL` | Unknown key, or none sent |
| `401 CREDENTIAL_REVOKED` | The key was revoked |
| `401 CREDENTIAL_EXPIRED` | The key's expiry date has passed |
| `403 PROJECT_ARCHIVED`, `PROJECT_UNAVAILABLE` | The key's application is archived or deleted |
| `403 SERVICE_ARCHIVED`, `SERVICE_UNAVAILABLE` | The target service is archived or deleted |
| `403 INGESTION_DISABLED` | Ingestion is turned off for the service |
| `403 SERVICE_SCOPE_MISMATCH` | A service-scoped key named another service |
| `404 UNKNOWN_SERVICE` | No such service in the key's application |
| `400 SERVICE_REQUIRED` | A project-wide key, but no service named |

## Limits

| Limit | Default | Error |
|---|---|---|
| Body size (compressed, for OTLP) | 1 MiB | `413 PAYLOAD_TOO_LARGE` |
| Body size after gzip decompression | 16 MiB | `413` |
| Batches per minute per key | 600 | `429 RATE_LIMITED`, with `Retry-After` |
| Processing queue | 200 batches | `503 INGEST_BUSY`, with `Retry-After` |
| Timestamps | 7 days old to 5 minutes ahead | Rejected (REST) or dropped (OTLP) |

## REST events

`POST /api/v1/ingest/v1/events`, `Content-Type: application/json`, uncompressed.

```json
{
  "service": "order-service",
  "events": [
    { "type": "performance", "name": "GET /orders/{id}", "timestamp": "2026-12-02T10:15:30Z",
      "httpMethod": "GET", "route": "/orders/{id}", "statusCode": 200, "durationMs": 42.5,
      "traceId": "4bf92f3577b34da6a3ce929d0e0e4736", "attributes": { "region": "ap-south-1" } },
    { "type": "error", "name": "PaymentDeclined", "timestamp": "2026-12-02T10:15:31Z",
      "message": "Card issuer declined", "errorType": "PaymentException", "stackTrace": "…" },
    { "type": "metric", "name": "queue.depth", "timestamp": "2026-12-02T10:15:32Z", "value": 17, "unit": "jobs" },
    { "type": "business", "name": "order.placed", "timestamp": "2026-12-02T10:15:33Z", "attributes": { "amount": 49.9 } }
  ]
}
```

| Field | Rules |
|---|---|
| `service` | Required with a project-wide key; optional with a service-scoped key, but must then match it. The service must exist. |
| `events` | 1 to 500 |
| `type` | `performance`, `error`, `metric`, `business`, `custom` |
| `name` | 1–200 characters, no control characters |
| `timestamp` | ISO 8601 with a time zone offset |
| `attributes` | Up to 50 keys of at most 100 characters; values are strings (up to 1,000 characters), numbers or booleans |
| `traceId`, `spanId` | 32 and 16 lower-case hexadecimal characters |
| `durationMs` (performance) | Required, 0 to 3,600,000 |
| `statusCode` (performance) | 100 to 599 |
| `route` or `path` (performance) | The template, or a raw path that PulseOps templates. Without either, the event is a timed measurement, not an API request. |
| `httpMethod` (performance) | |
| `value` (metric) | Required, a finite number; `unit` optional |
| `message`, `errorType`, `stackTrace` (error) | Up to 4,000, 200 and 16,000 characters; longer text is cut |

**Responses:** `202 {batchId, accepted}` when validated and queued. `400 VALIDATION_FAILED` with `fieldErrors` (such as `events[3].timestamp`) if any event is invalid; nothing from that batch is stored. `400 MALFORMED_JSON`, `EMPTY_BODY`. `415` for non-JSON or compressed bodies.

## Deployment announcements

`POST /api/v1/ingest/v1/deployments`, JSON, at most 16 KiB.

```json
{ "service": "order-service", "version": "1.4.3", "environment": "production",
  "commitSha": "a1b2c3d4", "description": "Faster checkout", "deployedAt": "2026-12-02T10:15:00Z" }
```

| Field | Rules |
|---|---|
| `service` | As for events |
| `version` | Required, 1–128 characters |
| `environment` | Up to 64 characters |
| `commitSha` | 7–64 hexadecimal characters; stored lower-case |
| `description` | Up to 1,000 characters |
| `deployedAt` | Within the last 30 days, not in the future; default now |

**Responses:** `201` with the stored deployment, including `previousVersion`. `400 VALIDATION_FAILED`; other errors as above.

## OpenTelemetry (OTLP/HTTP)

| Signal | Endpoint |
|---|---|
| Traces | `POST /otlp/v1/traces` |
| Logs | `POST /otlp/v1/logs` |
| Metrics | `POST /otlp/v1/metrics` |

Set `OTEL_EXPORTER_OTLP_ENDPOINT=<your PulseOps address>/otlp` and the SDK adds the rest.

| Aspect | Behaviour |
|---|---|
| Encoding | Binary protobuf only, `Content-Type: application/x-protobuf`. gRPC and OTLP/JSON get `415` with a hint. |
| Compression | `Content-Encoding: gzip`, or none |
| Service | A service-scoped key sends everything to its service. A project-wide key uses each resource's `service.name` (case-insensitive). |
| Spans | IDs must be 16 and 8 bytes and not all zeros. A span received twice is stored once. |
| Logs | Severity mapped to TRACE … FATAL; body at most 8,000 characters |
| Metrics | One row per metric, attribute set and minute. Up to 2,000 series per request; extra points are rejected. |
| Attributes | Up to 64 per item; keys up to 128 characters; string values up to 1,000 (stack traces 16,000) |

**Responses:** `200` with the standard `Export…ServiceResponse`. Items that can't be used (bad IDs, timestamps out of range, or with a project-wide key a resource naming an unknown or archived service while others are fine) are counted in `partial_success` (`rejected_spans`, `rejected_log_records`, `rejected_data_points`) with an `error_message`, so exporters log them instead of retrying.

Whole-request failures return a protobuf `google.rpc.Status` body: `400 MALFORMED_PROTOBUF`, `MALFORMED_GZIP`; the `401`, `403` and `404` errors above; `413`; `415`; `429` and `503` with `Retry-After: 30`.

The fields PulseOps reads are listed in [OpenTelemetry mapping](../send-data/opentelemetry-mapping.md).

## Redaction

On every endpoint, before anything is stored: attributes with secret-looking names become `[REDACTED]`; tokens, keys, passwords in URLs, secret `name=value` pairs and card numbers are scrubbed from text; SQL is reduced to its shape. Details in [Data privacy](../send-data/privacy.md).
