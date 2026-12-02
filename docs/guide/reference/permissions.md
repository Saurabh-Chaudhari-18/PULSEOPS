# Permissions

Every action in PulseOps needs a **permission**. Permissions are bundled into four fixed **roles**. A member has exactly one role per organization.

## Roles and their permissions

| Permission | What it allows | Owner | Admin | Member | Viewer |
|---|---|:-:|:-:|:-:|:-:|
| `project.read` | See applications, services and their connection status | ✓ | ✓ | ✓ | ✓ |
| `telemetry.read` | See monitoring, database figures, logs, traces, errors, service levels, the dependency map, deployments and retention settings | ✓ | ✓ | ✓ | ✓ |
| `incident.read` | See anomalies, incidents, root-cause analyses, alerts and replays | ✓ | ✓ | ✓ | ✓ |
| `analytics.read` | See analytics | ✓ | ✓ | ✓ | ✓ |
| `incident.manage` | Report, acknowledge, assign, resolve, close and comment on incidents; re-run analysis; dismiss anomalies; resolve, ignore, reopen and assign error issues; start, cancel and delete replays | ✓ | ✓ | ✓ | |
| `project.manage` | Create, change, archive, restore and delete applications and services; turn ingestion on and off; record and delete deployments; create, change and delete SLOs | ✓ | ✓ | | |
| `credential.manage` | List, create, rotate and revoke integration keys | ✓ | ✓ | | |
| `alert.manage` | Create and change alert rules (including SLO burn-rate rules) and channels; send test notifications | ✓ | ✓ | | |
| `org.members.manage` | Add and remove members and change their roles | ✓ | ✓ | | |
| `audit.read` | Read the audit log | ✓ | ✓ | | |
| `org.manage` | Rename and delete the organization; change data retention | ✓ | | | |

## Rules beyond permissions

- **The owner role.** Only an owner can make someone an owner, or change or remove an existing owner, even though admins hold `org.members.manage`.
- **The last owner** can't be removed, demoted or leave.
- **Every member** can see the organization, its members and roles, and leave it.
- **Any signed-in user** can create a new organization and becomes its owner.
- **Comments** can be deleted only by their author.

## How permissions are enforced

- The server checks the permission on **every request**, from the database, before the request is handled. A role change takes effect on the next request; no sign-out needed.
- The web app shows only what your role allows, but it's the server that decides. A hidden button can't be bypassed by calling the API.
- `GET /organizations/{orgId}/access` returns your role and permissions in an organization.
- Lacking a permission returns `403 MISSING_PERMISSION`; not being a member returns `404`.

## Integration keys are not people

Integration keys have no role and no permissions. They can only **send** telemetry and deployment announcements, for one service or one application, and nothing else.
