# Organizations and members API

Organizations, the people in them, roles and the audit log. Paths are relative to `/api/v1` and need a bearer token.

## Organizations

| Method and path | Permission | Body | Success |
|---|---|---|---|
| `POST /organizations` | Any signed-in user | `{name, description?}` | `201` with the organization; you become its owner |
| `GET /organizations` | Any signed-in user | | The organizations you belong to, each with `myRole` |
| `GET /organizations/{orgId}` | Member | | The organization |
| `PATCH /organizations/{orgId}` | `org.manage` | `{name?, description?}` | The organization |
| `DELETE /organizations/{orgId}` | `org.manage` | `{confirmSlug}` | `204`. Everyone loses access at once. `400 CONFIRMATION_MISMATCH` if the slug is wrong. |
| `GET /organizations/{orgId}/access` | Member | | `{organizationId, role, permissions[]}`: what **you** can do here |
| `GET /organizations/{orgId}/roles` | Member | | The roles and their permission codes |

An organization looks like:

```json
{ "id": "…", "name": "Acme", "slug": "acme-3f9a1c", "description": null,
  "status": "ACTIVE", "myRole": "OWNER", "createdAt": "2026-11-21T09:00:00Z" }
```

The slug is generated when the organization is created and never changes.

> [!NOTE]
> The web app has no button to delete an organization; it is available through this API only. Deletion is a soft delete: access ends immediately and data then expires through retention, but some records stay until an operator removes them. See [Known limitations](known-limitations.md).

## Members

| Method and path | Permission | Body | Success and errors |
|---|---|---|---|
| `GET /organizations/{orgId}/members` | Member | `page`, `size` | A page of `{memberId, userId, email, fullName, roleId, role, status, joinedAt}` |
| `POST /organizations/{orgId}/members` | `org.members.manage` | `{email, role}` | `201 {memberId}`. `404 USER_NOT_FOUND` (the person must have an account); `409 ALREADY_MEMBER`; `403 OWNER_REQUIRED`; `429` after 30 additions in an hour |
| `PATCH /organizations/{orgId}/members/{memberId}` | `org.members.manage` | `{role}` | `204`. `403 OWNER_REQUIRED`; `409 LAST_OWNER` |
| `DELETE /organizations/{orgId}/members/{memberId}` | `org.members.manage` | | `204`. `403 OWNER_REQUIRED`; `409 LAST_OWNER` |
| `POST /organizations/{orgId}/leave` | Member | | `204`. `409 LAST_OWNER` |

`role` is `OWNER`, `ADMIN`, `MEMBER` or `VIEWER` (any case). Only an owner can grant, change or remove the owner role, and the last owner can never be removed, demoted or leave. Changes apply on the person's next request.

## Audit log

| Method and path | Permission | Query | Success |
|---|---|---|---|
| `GET /organizations/{orgId}/audit-logs` | `audit.read` | `page`, `size`, `action` (a prefix, such as `member.` or `credential.`) | A page of `{id, actorId, actorEmail, action, resourceType, resourceId, ipAddress, detailsJson, createdAt}`, newest first |

The actions recorded are listed in [Audit log](../admin/audit-log.md). Secrets never appear in entries: key events show the key's name and prefix only, and webhook URLs are masked.

## Example: list members and their roles

```bash
curl -s "$BASE/organizations/$ORG/members?size=100" -H "Authorization: Bearer $TOKEN" \
  | jq -r '.content[] | "\(.role)\t\(.email)"'
```
