# PulseOps — Security

Security is a first-class requirement. This document describes the controls **as implemented**, and lists what is still pending. The full audit of 2026-12-01 (findings, fixes and open decisions) is in [SECURITY_AUDIT.md](SECURITY_AUDIT.md). Report vulnerabilities privately to the maintainers; do not open public issues for them.

## 1. Authentication

| Control | Implementation |
|---|---|
| Password hashing | BCrypt, cost 12 (ADR-004). Passwords > 72 bytes are **rejected**, never silently truncated. |
| Password policy | ≥ 12 chars; block-list of common passwords; ≠ email; not trivially repetitive (NIST 800-63B style, no composition rules). |
| Access tokens | JWT, HS256, 15-minute TTL, issuer-validated. Secret from `PULSEOPS_JWT_SECRET` (base64, ≥ 32 bytes) — **the app refuses to start without it**; there is no default key. Tokens carry identity only. |
| Refresh tokens | Opaque 256-bit random values; only **SHA-256 hashes** stored; **rotated on every use**; presenting an already-rotated token is treated as theft → **every session of that user is revoked** and the event is audited. |
| Refresh-token transport | HttpOnly + Secure + SameSite=Strict cookie, path-scoped to `/api/v1/auth`; never in response bodies (unreadable by page scripts/XSS). |
| CSRF | Bearer-token API calls are not CSRF-able (browsers never attach the header). Cookie endpoints (refresh, logout) also require `X-PulseOps-Client: web`, which cross-site requests cannot set without passing CORS preflight. |
| Logout / revocation | Signing out in one browser tab signs out every open tab of the web app at once and clears their cached data (a sign-in as someone else clears it too). Logout revokes the presented refresh token; "sign out everywhere", password change and password reset revoke all refresh tokens. Issued access tokens expire within 15 minutes. |
| Email verification | Required by default. One-time, hashed, expiring tokens; issuing a new one invalidates older ones. Dev profile logs links instead of emailing (`pulseops.mail.dev-log-only`, bound to the `dev` profile only). Production with verification on and no SMTP **fails at startup** rather than running in a state where nobody can verify. |
| Password reset | One-time, hashed, 30-minute tokens; reset revokes all sessions. Links carry the token in the URL fragment (`#token=…`), which browsers never send to servers, so it does not reach access logs or proxies; the app removes it from the address bar once read. |
| Account enumeration | Registration (with verification on), forgot-password and resend-verification return identical responses for known and unknown emails; existing-account owners get a notice email instead. Login runs a BCrypt comparison even for unknown emails. Emails are sent after commit and asynchronously, so response timing does not depend on whether mail was sent. Account status is only disclosed after the correct password is given. |
| Brute force | In-memory rate limits per IP and per email on login, registration, email sending, token submission and refresh (see API.md). Trade-off: per-email login limits let an attacker temporarily (5 min) block sign-in for a known email. Signed-in actions with their own limits: password change 5 per 15 min per user (stops guessing the password with a stolen session), adding members 30 per hour per user (slows account probing), test notifications 10 per hour per organization (stops mail-bombing). |

## 2. Authorization and tenant isolation

- **Membership is resolved per request** from the database, not embedded in tokens — role changes and removals take effect on the next request.
- `@RequiresPermission` on every privileged route, enforced before the controller runs. A permission annotation on a route without an organization scope fails closed (500), never open.
- Non-members get **404**, not 403, so organization IDs cannot be probed.
- Escalation rules: only an OWNER can grant/change/remove OWNER; the last OWNER cannot be removed or demoted (enforced under row locks against concurrent requests).
- **Defense in depth — PostgreSQL Row-Level Security** (ADR-006, ADR-009): `FORCE ROW LEVEL SECURITY` on all 33 tables that hold tenant data (checked by `verify_migrations.sh` for every table with an `organization_id`, so a new table without it fails CI) (the six without it — users, refresh and one-time tokens, the permission catalogue, job leases — hold none). Every pooled connection checkout sets `app.current_org_id` and `app.current_user_id` (empty when absent → policies match nothing → **fail closed**). A missing `WHERE organization_id = ?` in application code returns no rows instead of another tenant's data; a cross-tenant write is rejected by the database.
- The application **must** connect as a non-superuser role without `BYPASSRLS` (`pulseops_app`); superusers bypass RLS.
- If RLS ever blocks an application query (SQLSTATE 42501), it means an application-level check was missed: the request fails with a generic 500 and the full error is logged server-side. It never returns another tenant's data.

## 3. Audit logging

Append-only `audit_logs`: registration, email verification, logins and failed logins, refresh-token reuse, password changes/resets, session revocations, organization create/update/delete, member add/role change/remove/leave. Entries record actor, action, resource, client IP and user agent. The organization of an entry is always taken from the bound tenant context (RLS prevents writing into another tenant or forging platform-level rows from a tenant context). Audit entries share the transaction of the audited change.

## 4. Transport, headers and errors

- Security headers on API responses: `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, a `Permissions-Policy` denying camera, microphone, geolocation and payment, and no-cache on authenticated responses.
- The web app (nginx `stable` in the Docker deployment) sends its own CSP: scripts, fonts, images and API calls same-origin only; inline styles allowed because MUI injects them; no framing; `Strict-Transport-Security` (1 year), which browsers apply only over HTTPS.
- Web API limits (ADR-029): request bodies over 1 MiB are rejected with 413 (checked on the stream, so chunked bodies count too); 600 requests per minute per signed-in user (429). Ingestion has its own limits (§5).
- CORS: explicit allow-list (`PULSEOPS_CORS_ORIGINS`), credentials allowed only for those origins.
- Errors never include stack traces, SQL, or constraint names; unexpected exceptions are logged server-side and returned as generic `INTERNAL_ERROR`.
- Client IPs come from the socket unless `PULSEOPS_FORWARD_HEADERS` is set — only enable it behind a trusted reverse proxy, otherwise clients could spoof `X-Forwarded-For` to dodge rate limits.
- HTTPS: terminate TLS at a reverse proxy in front of the web container ([DEPLOYMENT.md](DEPLOYMENT.md) §4); keep `PULSEOPS_COOKIE_SECURE=true`. In Docker only the web container publishes a port, bound to `127.0.0.1` by default; it overwrites `X-Forwarded-For` and accepts a forwarded client address only from `PULSEOPS_TRUSTED_PROXY`.
- All actuator endpoints except `health` (no details) and `info` are unexposed; everything not explicitly routed is denied.

## 5. Integration credentials and telemetry

| Control | Implementation |
|---|---|
| Key generation | `po_` + 256 bits from `SecureRandom` (recognizable prefix for secret scanners) |
| Storage | SHA-256 hash only; a 12-character non-secret prefix for display. Shown once (`Cache-Control: no-store`), never retrievable |
| Lifecycle | Expiry (1–365 days, optional), revocation, rotation with optional grace period (≤ 72 h), last-used tracking; keys of deleted projects/services are revoked in the same transaction |
| Scope | Project-wide or single service; service-scoped keys cannot send for other services; telemetry can only target existing, active services of the key's project |
| Lookup under RLS | Hash-scoped SELECT policy (ADR-015): a key's row is visible only to a transaction presenting that key's hash; then all work runs in the key's tenant context |
| Separate auth path | Ingestion has its own security filter chain: no JWT parsing, no CORS, no cookies |
| Abuse limits | 1 MiB bodies (enforced on the stream, not just Content-Length), 500 events/batch, 50 attributes/event, per-key rate limit (429), bounded queue (503) |
| Redaction at ingest | Secret-named attributes → `[REDACTED]`; bearer/basic tokens, JWTs, PulseOps keys, URL credentials, secret-named pairs in `=`, `:` and JSON form (including prefixed names such as `access_token`, `client_secret`, `X-Amz-Signature`) and Luhn-valid card numbers scrubbed from messages, stack traces, span and event names and attribute values. SQL statements are reduced to their shape (literals → `?`, even when cut off). Request bodies are never collected. Over-redaction is preferred |
| Input processing cost | Every pattern applied to telemetry runs in linear time on bounded input (SQL ≤ 20,000 characters, log fingerprints ≤ 1,000), so crafted text cannot crash or slow ingestion and analysis |
| Input validation | Strict types/ranges per field; timestamps limited to −7 d/+5 min; trace/span IDs must be W3C hex; control characters rejected in names; whole batch rejected on any error |

## 6. Outbound requests (alerts)

- Webhook and Slack targets must be `https` (plain `http` only with `PULSEOPS_ALLOW_HTTP_WEBHOOKS=true`) and may not carry credentials in the URL.
- **SSRF guard:** every time a notification is sent, the target host is resolved and refused if any address is loopback, private, link-local (including cloud metadata `169.254.169.254`), carrier-grade NAT, multicast or unique-local IPv6, unless `PULSEOPS_ALLOW_PRIVATE_WEBHOOKS=true`. Scheme and URL credentials are checked when the channel is saved. Redirects are not followed; requests time out after 5 seconds.
- Target URLs are masked in every API response and in the audit log; delivery errors are stored without response bodies.
- Email subjects are forced onto one line, and alert, channel and incident names reject control characters, so names cannot inject mail headers. Failed sends log the recipient masked (`ja***@example.com`). The mail server's certificate host name is checked; connections time out after 10 s.
- The ML service is called with a shared secret over the internal network; it has no database access, so it cannot read across tenants even if compromised.

## 6a. Deployments and background jobs

- Pipelines announce deployments with the same integration key as telemetry, through the ingestion security chain (no user session, no cookies); bodies are capped at 16 KiB, and the key's rate limit applies. Recording or deleting a deployment in the web app needs `project.manage` and is audited.
- Detected versions come only from telemetry already attributed to a service by its key, so one tenant cannot create deployments in another.
- The `job_leases` table holds only job names, instance names (host name and a random id) and times — no tenant data.
- Background jobs (detection, alert evaluation, retention) process each organization inside its own error boundary: a failure caused by one tenant's data never stops the run for the others.
- The job status endpoints (`…/anomalies/detection-status`, `…/alerts/status`, `…/retention/status`) return only the caller's organization's figures; errors are shown to a tenant only when its own data was affected, and then only as a generic message (details stay in the operator's logs).

## 7. Data retention and deletion

Raw telemetry (spans, logs, database calls, events) is kept 7 days, metrics 30 days, and ended anomalies not linked to an incident and resolved alert history 365 days by default; owners and admins can change this per organization, and every change is audited. The hourly cleanup works one tenant at a time in batches. Incidents, their timelines and the anomalies linked to them are never deleted automatically. Deleting an organization marks it deleted and removes everyone's access immediately, but its rows stay in the database until an operator removes them (KNOWN_ISSUES #53).

## 8. Secrets

- No secrets in the repository; all configuration via environment variables (see DEVELOPMENT.md).
- One-time tokens and refresh tokens: hashed at rest. Integration keys follow the same rule and are shown once (§5).
- Email bodies containing one-time links are never logged on failure; the dev mail mode logs them by design and is restricted to the `dev` profile.

- Dependencies: GitHub Actions runs `npm audit --audit-level=high` on every push; Dependabot proposes Maven, npm, pip, Docker and Actions updates weekly. The backend is on Spring Boot 3.5.16, the final open-source 3.5 release; the 3.5 line reached end of open-source support on 2026-06-30 (KNOWN_ISSUES #61).
- `dev-bootstrap` (demo account with a published password) refuses non-local addresses unless explicitly allowed **and** given a different password.

## 9. Security test coverage

| Requirement | Where it is tested |
|---|---|
| Cross-tenant isolation (database) | `scripts/verify_migrations.sh` (cross-tenant reads empty, writes rejected, no context fails closed, discovery read-only and transaction-scoped — V1–V15); `TenantIsolationIntegrationTest` (through the real data source) |
| Cross-tenant isolation (API) | `FullJourneyIntegrationTest`: a signed-in outsider gets 404 for the organization, its projects, service monitoring, a trace, anomalies, incidents, an incident and its analysis, alert rules and history, analytics and retention. The same membership check guards every other organization route (interceptor test) |
| Unauthorized access | `TenantContextInterceptorTest` (member without the permission → 403, non-member → 404, permission without organization scope fails closed); journey tests (401 without a token, 404 for non-members, CSRF header required on cookie endpoints) |
| Authentication | Auth service and journey tests: password policy, verification required, refresh rotation and reuse detection revoking all sessions, logout, CSRF header on cookie endpoints |
| Integration keys | Ingestion and credential tests (`IntegrationCredentialTest`, journey): unknown, revoked, expired and wrong-service keys rejected; rotation grace period |
| Injection | Parameterised SQL everywhere (by review); `LIKE` patterns escaped (`LikePatternsTest`); table names only from constants (`RetentionPolicyTest`) |
| Payload and rate limits | Ingestion tests (413, batch size, 429 per key, 503 when the queue is full); `ApiLimitsFilterTest` (413 incl. streamed bodies, per-user 429) |
| Sensitive data | Redaction tests (tokens, JWTs, keys, URL credentials, prefixed and JSON secret pairs, card numbers, secret-named attributes); webhook URL masking (`WebhookTargetsTest`); masked emails and single-line subjects (`MailHygieneTest`); link tokens read from the fragment and removed (`linkToken.test.ts`) |
| Crafted input (denial of service) | `OtlpMappingTest.sqlSanitizerSurvivesHugeLiteralsAndInListsAndNeverLeaksCutLiterals`, `LogFingerprintsTest.hugeCraftedLinesNeitherCrashNorSlowDown` |
| Abuse of signed-in actions | `SensitiveActionLimitsTest` (password change, member addition, test notifications) |
| SSRF | `WebhookTargetsTest` (schemes, URL credentials, 10 internal address forms incl. metadata and IPv6 unique-local) |
| Deployments and dependency map | Journey: deployment announcements need a valid integration key (401 otherwise) and are validated (400); an outsider gets 404 for the organization's deployments, for recording one, and for its dependency map; `verify_migrations.sh` checks deployments are tenant-isolated (cross-tenant writes rejected, reads empty). The dependency map strips credentials and query strings from URL hosts (SQL checked on PostgreSQL 16) |
| Dependencies | `npm audit` in CI |

**Not yet tested:** cross-tenant job status by an automated test (fixed and reviewed in the audit), an external penetration test, browser-level XSS testing of the web app, and load behaviour under attack (the JMeter plan covers normal load only).

## 10. Known gaps (tracked in KNOWN_ISSUES.md)

- Rate limits are per backend instance; a multi-instance SaaS needs a shared limiter (#51). Background jobs already run on one instance at a time (ADR-032).
- No email invitations for people without an account yet (#7).
- Access tokens cannot be revoked before their 15-minute expiry (by design; short TTL) (#9).
- The ingestion queue is in memory: accepted batches can be lost if the backend crashes (#11, ADR-016).
- Webhook URLs are stored unencrypted in the database; protect backups (#48). Webhooks are not signed (#50).
- The SSRF check does not pin the resolved address, so DNS rebinding between check and request is not caught (#49).
- No automated scanning of Java and Python dependencies beyond Dependabot alerts.
- Spring Boot 3.5 no longer receives open-source security fixes; move to Spring Boot 4 (#61).
- No self-service account deletion or data export (#62); members see each other's email addresses (#63); platform audit entries with IP addresses are kept indefinitely (#64).
- Deleting an organization is a soft delete; its data must be purged by an operator (#53).
