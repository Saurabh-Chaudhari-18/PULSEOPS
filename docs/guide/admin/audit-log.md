# Audit log

A permanent record of every change to your organization: who did what, when, and from where.

**Set up → Settings → Audit log** shows entries newest first with **When**, **Who** (the person's email, or *PulseOps* for automatic actions), **Action** and **Details**. Owners and admins can read it.

## Filtering

Type the start of an action in **Filter by action**: `incident.` shows everything about incidents, `member.` every membership change, `credential.` every key event.

## What is recorded

| Area | Actions |
|---|---|
| Organization | `organization.created`, `organization.updated`, `organization.deleted` |
| Members | `member.added`, `member.role_changed`, `member.removed`, `member.left` |
| Applications | `project.created`, `project.updated`, `project.archived`, `project.restored`, `project.deleted` |
| Services | `service.created`, `service.updated`, `service.archived`, `service.restored`, `service.deleted` |
| Connections | `integration.configured` (method chosen), `integration.disabled`, `integration.enabled` |
| Integration keys | `credential.created`, `credential.rotated`, `credential.revoked`, and `credential.revoked_with_project` / `credential.revoked_with_service` when a deletion revoked them |
| Deployments | `deployment.recorded`, `deployment.deleted` |
| Service levels | `slo.created`, `slo.updated`, `slo.deleted` |
| Errors | `error_issue.updated` (resolved, ignored, reopened or assigned) |
| Replay | `replay.created`, `replay.cancelled`, `replay.deleted` |
| Incidents and anomalies | `incident.created`, `incident.updated`, `incident.analysis_run`, `anomaly.dismissed` |
| Alerts | `alert_rule.created`, `alert_rule.updated`, `alert_rule.deleted`, `notification_channel.created`, `notification_channel.updated`, `notification_channel.deleted`, `notification_channel.tested` |
| Retention | `retention.updated`, `retention.reset` |

Each entry stores the resource it concerns and, where relevant, details such as the old and new role. **Secrets never appear**: a key event shows the key's name and prefix, never the key.

Account events (`user.registered`, `user.email_verified`, `auth.login`, `auth.login_failed`, `auth.password_reset_requested`, `auth.password_reset`, `user.password_changed`, `user.profile_updated`, `auth.sessions_revoked`, and `auth.refresh_token_reuse_detected` when a stolen session token is detected) are recorded too, with the client's IP address, in a platform-level log that belongs to no organization. Only the server's operator can read it, directly in the database.

## Using it

- **Who changed this alert rule?** Filter `alert_rule.`
- **Who had access in March?** Filter `member.` and read back.
- **Who revoked the key that broke production?** Filter `credential.`
- **Security review:** export with the API (`GET /audit-logs`, paged) into your own records.

The audit log cannot be edited or deleted from the app, and retention never removes it.

## Related

- [API reference: audit log](../reference/api-organizations.md#audit-log)
- [Security model](../self-hosting/security.md)
