# Data privacy

Telemetry is full of things nobody meant to collect: a password in a query string, a token in a header, a card number in an error message. PulseOps removes the common cases **before anything is stored**, on every route in (OpenTelemetry and REST alike). This page says exactly what is removed, what isn't, and what you should do on your side.

## What PulseOps removes

### Attributes with secret-looking names

The attribute **name** is lower-cased and stripped of everything but letters and digits. If it then contains any of these words, the **value** is replaced with `[REDACTED]`:

`password`, `passwd`, `passphrase`, `secret`, `token`, `authorization`, `cookie`, `apikey`, `accesskey`, `privatekey`, `credential`, `cardnumber`, `creditcard`, `cvv`, `cvc`, `ssn`, `sessionid`

Short names are matched only when they are the whole name: `auth`, `pwd`, `pin`, `pan`, `jwt`, `otp`.

So `http.request.header.authorization`, `db.password`, `X-Api-Key`, `user.session_id` and `stripe_secret` are all redacted. The rule errs on the side of caution: an attribute called `tokenizer` is redacted too.

### Secrets inside text

Log bodies, error messages, stack traces, span names, span status messages and string attribute values are scanned, and these are replaced with `[REDACTED]`:

| Found in text | Example |
|---|---|
| PulseOps integration keys | `po_` followed by 43 characters |
| JSON Web Tokens | `eyJhbGciOi…` (three dot-separated parts) |
| Bearer and Basic credentials | `Bearer abc123…`, `Basic dXNlcjpw…` |
| Passwords in URLs | `postgres://app:hunter2@db` → `postgres://[REDACTED]@db` |
| `name=value` pairs whose name ends in a secret word | `password=…`, `access_token: …`, `"client_secret":"…"`, `X-Amz-Signature=…` |
| Payment card numbers | 13 to 19 digits that pass the Luhn check. Order numbers and other IDs that fail it are left alone. |

### SQL values

Database statements are reduced to their **shape**: every number, string and hex literal becomes `?`. `SELECT * FROM users WHERE email = 'ana@example.com'` is stored as `SELECT * FROM users WHERE email = ?`. The OpenTelemetry Java agent already does this; PulseOps does it again in case an SDK was configured not to.

### Command lines

`process.command_line`, `process.command_args` and `process.command` are dropped entirely, because start commands often carry passwords.

## What PulseOps does not remove

> [!WARNING]
> Redaction catches secrets by pattern. It does **not** recognise personal data in general. Names, email addresses, phone numbers, IP addresses and user IDs in log messages or attributes are stored as sent.

Specifically:

- **Log messages** you write, such as `Order placed by ana@example.com`, are stored as written.
- **Database error messages** come from the driver and sometimes include the offending value, for example a duplicate key. Secrets and card numbers are still scrubbed from them.
- **Client IP addresses** (`client.address`) and user identifiers (`enduser.id`) set by instrumentation are kept as attributes.

If you are subject to GDPR, India's DPDP Act or similar rules, decide what you need and remove the rest **before** it leaves your systems:

- Don't log personal data you don't need; log an ID instead of an email address.
- Use an [OpenTelemetry Collector](collector.md) with the `attributes` or `transform` processor to delete or hash attributes such as `client.address` and `enduser.id`.
- Keep raw data only as long as you need it (below).

## How long data is kept

The hourly retention job deletes data older than the organization's retention settings. Defaults:

| Data | Kept |
|---|---|
| Raw telemetry: logs, traces, individual database calls, REST events | 7 days |
| Per-minute API metrics and OpenTelemetry metric points | 30 days |
| Ended anomalies not linked to an incident, and resolved alert history | 365 days |

Incidents, their timelines and analyses, and the audit log are not deleted by retention.

Owners can change each period under **Set up → Settings → Data retention**. See [Data retention](../admin/data-retention.md).

## Who can see the data

Telemetry belongs to one organization and is isolated in the database with PostgreSQL row-level security, so a bug in one query can't show another organization's data. Inside the organization, every member with a role that includes `telemetry.read` (viewers included) can read logs and traces. See [Team and roles](../admin/team-and-roles.md).

## Keys are secrets too

Anyone holding an integration key can send data into your application. Treat keys like passwords: keep them in a secret store, give each service its own key, set an expiry where you can, and if one leaks, follow [Rotate a leaked key](../workflows/rotate-a-leaked-key.md).
