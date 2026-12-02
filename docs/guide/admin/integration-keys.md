# Integration keys

An integration key lets an application send telemetry to PulseOps, and nothing else. Keys are created per application, shown once, and can be limited to one service, set to expire, rotated without downtime and revoked at once.

## What a key can and cannot do

| Can | Cannot |
|---|---|
| Send traces, logs and metrics over OTLP | Read any data |
| Send REST events | Call the management API (projects, members, incidents…) |
| Announce deployments | Sign in to the app |
| | Send data for another application |

Keys look like `po_` followed by 43 characters. PulseOps stores only a **SHA-256 hash** of each key and a short prefix (such as `po_dzgs`) to tell keys apart, so a key cannot be shown again after it is created, not even to an owner, and a database leak does not reveal usable keys.

## Create a key

On the application's page, under **Integration keys**, select **Create key**:

| Field | Options |
|---|---|
| **Key name** | What it is for, such as *order-service production* |
| **Can send data for** | **One service** of the application, or **Any service in this project** |
| **Expires** | **Never** (revoke it when no longer needed), **In 30 days**, **In 90 days**, **In a year** |

The key is shown **once** with a **Copy key** button. Store it in your secret manager or deployment configuration straight away.

On a service's **Connection** tab, **Create a key for this service** is a shortcut: a key for that service only, named after it, that does not expire.

### One service, or any service?

| | Service key | Application-wide key |
|---|---|---|
| Data goes to | Always the key's service, whatever the data says | The service named in the data (`service.name` for OTLP, `service` for REST) |
| Best for | One deployable, one key: the safest default | An OpenTelemetry Collector or gateway sending for many services |
| If it leaks | Only one service's data can be forged | Any service of the application |

## The keys list

| Column | Meaning |
|---|---|
| **Name** | And its prefix |
| **Can send for** | One service, or any service |
| **Status** | *Active*, *Expired* or *Revoked* |
| **Last used** | When it last sent data (updated at most every few minutes) |

A key that has not been used for months is a candidate for revocation.

## Rotate a key

Rotation replaces a key without an outage:

1. Select **Rotate** on the key, then **Rotate key**.
2. A new key with the same scope is shown once. Copy it.
3. The **old key keeps working for 24 hours**, then stops.
4. Deploy the new key everywhere within those 24 hours.

The new key records which key it replaced. Through the API you can choose a grace period from 0 (the old key stops at once) to 72 hours.

## Revoke a key

**Revoke** stops the key immediately: applications using it are rejected with `401 CREDENTIAL_REVOKED` from the next request. This cannot be undone; create a new key if needed.

> [!CAUTION]
> If a key has leaked, **revoke** it (do not just rotate it): rotation leaves the old key working for 24 hours. Follow [Rotate a leaked key](../workflows/rotate-a-leaked-key.md).

## Keys and lifecycle events

| Event | Effect on keys |
|---|---|
| Key's expiry date passes | Status becomes *Expired*; requests get `401 CREDENTIAL_EXPIRED` |
| Application archived | Keys stay, but the application accepts no data (`403 PROJECT_ARCHIVED`) |
| Application deleted | **All** its keys are revoked |
| Service deleted | Keys for that service only are revoked |
| Service ingestion turned off | Keys stay; that service's data is rejected (`403 INGESTION_DISABLED`) |

## Using a key

Send it in the `X-PulseOps-Key` header (or as `Authorization: Bearer po_…`):

```bash
# OpenTelemetry exporters
OTEL_EXPORTER_OTLP_HEADERS=x-pulseops-key=po_your_key

# REST
curl -H "X-PulseOps-Key: po_your_key" …
```

Never put keys in source code, images or front-end code that runs in browsers: anyone with the key can send data as your service.

## Who can do this

Owners and admins create, rotate and revoke keys (permission `credential.manage`). Every key action is recorded in the [audit log](audit-log.md).

## Related

- [How ingestion works](../send-data/how-ingestion-works.md)
- [API reference: integration keys](../reference/api-projects.md#integration-keys)
