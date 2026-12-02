# Configuration

Every PulseOps setting is an environment variable. Nothing is hard-coded: the same images run on a laptop and on a hosted service, configured only by what you pass in.

## Where to set them

| How you run PulseOps | Where variables go |
|---|---|
| Docker Compose | `deployment/.env` for the variables the Compose file passes on (listed under *Docker Compose* below). SMTP settings go in `deployment/smtp.env`. |
| Docker Compose, other backend variables | A `deployment/docker-compose.override.yml` that adds them to the backend (example below) |
| Running the backend directly (IntelliJ, `mvn`, `java -jar`) | The process environment, or your IDE's run configuration |

The Compose file passes only a chosen set of variables to the backend. To set any other, create `deployment/docker-compose.override.yml` next to it; Compose reads it automatically:

```yaml
services:
  backend:
    environment:
      PULSEOPS_INGEST_MAX_BYTES: "4194304"
      PULSEOPS_ALLOW_PRIVATE_WEBHOOKS: "true"
```

Then `docker compose up -d` again. (The web container itself accepts request bodies up to 4 MiB, so that is the practical ceiling for `PULSEOPS_INGEST_MAX_BYTES` behind it.) Keep secrets out of the override file; put them in `.env` and refer to them as `${NAME}`.

> [!CAUTION]
> `.env` and `smtp.env` hold secrets. Make them readable only by the operator and never commit them; both are already in `.gitignore`.

## Docker Compose

These are read from `deployment/.env`.

| Variable | Default | Purpose |
|---|---|---|
| `POSTGRES_SUPERUSER_PASSWORD` | **required** | The database superuser. Used only by the first-start script and for maintenance. |
| `PULSEOPS_DB_PASSWORD` | **required** | Password of `pulseops_app`, the role the backend connects as |
| `PULSEOPS_JWT_SECRET` | **required** | Signs sign-in tokens. Base64, at least 32 bytes once decoded. Changing it signs everyone out. |
| `PULSEOPS_ML_SECRET` | **required** | Shared by the backend and the ML service; at least 32 characters |
| `PULSEOPS_PUBLIC_URL` | `http://localhost:8088` | The address people type into the browser. Used in email links and as the allowed web origin. |
| `PULSEOPS_INGEST_PUBLIC_URL` | `http://localhost:8088` | The address applications send telemetry to, shown in connection guides |
| `PULSEOPS_BIND_ADDRESS` | `127.0.0.1` | The host interface the web container listens on |
| `PULSEOPS_HTTP_PORT` | `8088` | The host port |
| `PULSEOPS_TRUSTED_PROXY` | `127.0.0.1/32` | The address range of a reverse proxy whose `X-Forwarded-For` is trusted |
| `PULSEOPS_COOKIE_SECURE` | `true` | Secure flag on the sign-in cookie. Keep `true`; it works over HTTPS and on `http://localhost`. |
| `PULSEOPS_REQUIRE_EMAIL_VERIFICATION` | `true` | Require a verified email before sign-in. Needs SMTP. |
| `PULSEOPS_MAIL_FROM` | `no-reply@pulseops.local` | Sender address of every email |
| `PULSEOPS_DB_POOL_SIZE` | `10` | Database connections in the backend's pool |
| `PULSEOPS_ANOMALY_SENSITIVITY` | `medium` | `low`, `medium` or `high`. See [Detection rules](../reference/detection-rules.md). |
| `PULSEOPS_ALERTS_ENABLED` | `true` | Turn alert evaluation off entirely |
| `PULSEOPS_RETENTION_RAW_DAYS` | `7` | Default retention for raw telemetry |
| `PULSEOPS_RETENTION_METRICS_DAYS` | `30` | Default retention for per-minute metrics |
| `PULSEOPS_RETENTION_INTELLIGENCE_DAYS` | `365` | Default retention for ended anomalies and alert history |
| `PULSEOPS_API_RATE_PER_USER` | `600` | Web API requests per minute per signed-in user |
| `PULSEOPS_INGEST_RATE_PER_KEY` | `600` | Ingestion batches per minute per integration key |

## All backend variables

### Database

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_DB_URL` | `jdbc:postgresql://localhost:5432/pulseops` | JDBC URL |
| `PULSEOPS_DB_USER` | `pulseops_app` | Must **not** be a superuser or have `BYPASSRLS`, or row-level security stops protecting tenants |
| `PULSEOPS_DB_PASSWORD` | empty | |
| `PULSEOPS_DB_POOL_SIZE` | `10` | |

### Web, sign-in and security

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_PORT` | `8080` | The backend's HTTP port |
| `PULSEOPS_PUBLIC_URL` | `http://localhost:5173` | Base URL for links in emails and alerts |
| `PULSEOPS_CORS_ORIGINS` | `http://localhost:5173` | Comma-separated web origins allowed to call the API |
| `PULSEOPS_JWT_SECRET` | **required** | The backend refuses to start without it |
| `PULSEOPS_JWT_ACCESS_TTL` | `15m` | Access-token lifetime |
| `PULSEOPS_JWT_REFRESH_TTL` | `14d` | How long a browser stays signed in without activity |
| `PULSEOPS_COOKIE_SECURE` | `true` | |
| `PULSEOPS_FORWARD_HEADERS` | `none` | `native` only behind a trusted proxy that overwrites `X-Forwarded-For` (the Compose file sets it, because the web container does) |
| `PULSEOPS_API_RATE_PER_USER` | `600` | Requests per minute per signed-in user |
| `PULSEOPS_API_MAX_REQUEST_BYTES` | `1048576` | Largest web API request body |

### Accounts and email

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_REQUIRE_EMAIL_VERIFICATION` | `true` | |
| `PULSEOPS_VERIFICATION_TOKEN_TTL` | `24h` | How long a verification link works |
| `PULSEOPS_RESET_TOKEN_TTL` | `30m` | How long a password-reset link works |
| `PULSEOPS_MAIL_FROM` | `no-reply@pulseops.local` | |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | unset | SMTP server. See [Email](email.md). |

### Ingestion

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_INGEST_PUBLIC_URL` | `http://localhost:8080` | |
| `PULSEOPS_INGEST_MAX_BYTES` | `1048576` | Largest request body (compressed size for OTLP) |
| `PULSEOPS_INGEST_MAX_BATCH` | `500` | Events per REST batch |
| `PULSEOPS_INGEST_QUEUE_CAPACITY` | `200` | Batches waiting for storage before new ones get `503` |
| `PULSEOPS_INGEST_WORKERS` | `2` | Storage threads |
| `PULSEOPS_INGEST_RATE_PER_KEY` | `600` | Batches per minute per key |

### Anomaly detection

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_ML_URL` | `http://localhost:8500` | Where the ML service is |
| `PULSEOPS_ML_SECRET` | empty | Must match the ML service's |
| `PULSEOPS_ANOMALY_DETECTION` | `true` | Turn detection off |
| `PULSEOPS_ANOMALY_INTERVAL` | `60s` | How often detection runs |
| `PULSEOPS_ANOMALY_SENSITIVITY` | `medium` | `low`, `medium`, `high` |

### Alerts

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_ALERTS_ENABLED` | `true` | |
| `PULSEOPS_ALERTS_INTERVAL` | `60s` | How often rules are evaluated |
| `PULSEOPS_WEBHOOK_TIMEOUT` | `5s` | Webhook and Slack request timeout |
| `PULSEOPS_ALLOW_HTTP_WEBHOOKS` | `false` | Allow `http://` webhook targets. Testing only. |
| `PULSEOPS_ALLOW_PRIVATE_WEBHOOKS` | `false` | Allow webhook targets on private, loopback and link-local addresses. Only for a trusted network: it allows requests to internal systems. |

### Retention

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_RETENTION_ENABLED` | `true` | Turn the cleanup job off |
| `PULSEOPS_RETENTION_INTERVAL` | `1h` | How often it runs |
| `PULSEOPS_RETENTION_RAW_DAYS` | `7` | Server default; organizations can override |
| `PULSEOPS_RETENTION_METRICS_DAYS` | `30` | |
| `PULSEOPS_RETENTION_INTELLIGENCE_DAYS` | `365` | |

### Profiles

| `SPRING_PROFILES_ACTIVE` | Effect |
|---|---|
| `prod` (Docker) | Real email; SMTP required when verification is on |
| `dev` | Emails are written to the backend's log instead of sent, so you can register without SMTP. Never use on a shared installation. |

## ML service variables

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_ML_SECRET` | **required** | At least 32 characters; the same value as the backend's |
| `PULSEOPS_ML_MAX_BODY_BYTES` | `4194304` | Largest request accepted |
| `PULSEOPS_ML_ALLOW_INSECURE` | `false` | Skip the secret check. Local experiments only. |

## Web container variables

| Variable | Default | Purpose |
|---|---|---|
| `PULSEOPS_TRUSTED_PROXY` | `127.0.0.1/32` | The proxy whose forwarded client address nginx accepts |

## Durations and sizes

Durations take a number and a unit: `30s`, `15m`, `24h`, `14d`. Sizes are in bytes: `1048576` is 1 MiB.
