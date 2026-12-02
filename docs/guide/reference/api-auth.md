# Authentication API

Accounts, sign-in and sessions. These endpoints need no organization. Paths are relative to `/api/v1`.

## How sessions work

| Token | Where it lives | Lifetime |
|---|---|---|
| **Access token** (JWT) | Returned in the response body; you send it as `Authorization: Bearer …` | 15 minutes |
| **Refresh token** | Only in the `pulseops_refresh` cookie (HttpOnly, Secure, SameSite=Strict, path `/api/v1/auth`). Never in a response body. | 14 days without use |

When the access token expires, call `/auth/refresh` with the cookie to get a new one. Each refresh **rotates** the refresh token. Presenting an old refresh token again is treated as theft: **every** session of that user ends.

`/auth/refresh` and `/auth/logout` also need the header `X-PulseOps-Client: web`, which a cross-site page can't send. This protects the cookie from cross-site request forgery.

## Endpoints

| Method and path | Body | Success | Errors |
|---|---|---|---|
| `POST /auth/register` | `{email, password, fullName}` | `202 {status: "verification_pending"}`; `201 {status: "active"}` when verification is off | `400 WEAK_PASSWORD`, `PASSWORD_TOO_LONG`, `VALIDATION_FAILED`; `409 EMAIL_IN_USE` (only when verification is off) |
| `POST /auth/verify-email` | `{token}` | `200` | `400 INVALID_OR_EXPIRED_TOKEN` |
| `POST /auth/resend-verification` | `{email}` | `202`, always | `429` |
| `POST /auth/login` | `{email, password}` | `200 {accessToken, tokenType, expiresAt, user}` and the refresh cookie | `401 INVALID_CREDENTIALS`; `403 EMAIL_NOT_VERIFIED`, `ACCOUNT_DISABLED`; `429` |
| `POST /auth/refresh` | none (cookie) | `200`, same as login; the cookie is rotated | `401 SESSION_INVALID`; `401 SESSION_REVOKED` (reuse detected); `403 CSRF_CHECK_FAILED` |
| `POST /auth/logout` | none (cookie) | `204`; the cookie is cleared | `403 CSRF_CHECK_FAILED` |
| `POST /auth/forgot-password` | `{email}` | `202`, always | `429` |
| `POST /auth/reset-password` | `{token, newPassword}` | `204`; every session ends | `400 INVALID_OR_EXPIRED_TOKEN`, `WEAK_PASSWORD` |

`register`, `resend-verification` and `forgot-password` answer the same whether or not the email has an account, so they can't be used to find accounts. (With verification off, `register` does reveal it; see [Known limitations](known-limitations.md).)

### Links in emails

Verification and reset emails link to `<PULSEOPS_PUBLIC_URL>/verify-email#token=…` and `…/reset-password#token=…`. The token is after `#`, so browsers never send it to a server; the web app reads it and posts it to the endpoints above.

### Passwords

At least 12 characters and at most 72 bytes; not a common password; not the email address; not trivially repetitive (such as `aaaaaaaaaaaa`). Over 72 bytes is rejected, never silently cut.

## Your account

Bearer token required.

| Method and path | Body | Success |
|---|---|---|
| `GET /users/me` | | `{id, email, fullName, status, emailVerifiedAt, lastLoginAt, createdAt}` |
| `PATCH /users/me` | `{fullName}` | The updated user |
| `POST /users/me/password` | `{currentPassword, newPassword}` | `204`; every session ends, including this one. `429` after 5 attempts in 15 minutes. |
| `POST /users/me/sessions/revoke-all` | | `204`: sign out everywhere |

## Rate limits

| Action | Limit |
|---|---|
| Sign in | 30 per 5 minutes per address; 10 per 5 minutes per email |
| Register | 10 per hour per address |
| Verification and reset emails | 10 per hour per address; 3 per hour per email |
| Submitting a token | 20 per 10 minutes per address |
| Refresh | 120 per 5 minutes per address |
| Change password | 5 per 15 minutes per user |

## Example: a script that refreshes

Scripts that run longer than 15 minutes can keep the cookie in a jar:

```bash
BASE=https://pulseops.example.com/api/v1
TOKEN=$(curl -s -c jar.txt -X POST "$BASE/auth/login" -H "Content-Type: application/json" \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" | jq -r .accessToken)

# … later, when a call returns 401:
TOKEN=$(curl -s -b jar.txt -c jar.txt -X POST "$BASE/auth/refresh" -H "X-PulseOps-Client: web" | jq -r .accessToken)
```

Run refreshes one at a time: two concurrent refreshes with the same cookie look like token theft and end every session.

> [!NOTE]
> The refresh cookie is marked *Secure*, so it is only sent over HTTPS or to `localhost`.
