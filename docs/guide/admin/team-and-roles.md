# Team and roles

Who can see your organization and what each person can change.

**Set up → Team** lists everyone in the organization with their **Name** (and email), **Role** and when they **Joined**.

## Roles

| | Owner | Admin | Member | Viewer |
|---|:-:|:-:|:-:|:-:|
| See monitoring, logs, traces, dependency map, deployments | ✓ | ✓ | ✓ | ✓ |
| See anomalies, incidents, analysis, alerts, analytics | ✓ | ✓ | ✓ | ✓ |
| See applications, services and team | ✓ | ✓ | ✓ | ✓ |
| Work on incidents: report, acknowledge, assign, comment, resolve, re-analyse; dismiss anomalies | ✓ | ✓ | ✓ | — |
| Create and change applications, services, deployments | ✓ | ✓ | — | — |
| Create, rotate and revoke integration keys | ✓ | ✓ | — | — |
| Create and change alert rules and channels | ✓ | ✓ | — | — |
| Add, remove and change the role of members | ✓ | ✓ | — | — |
| Read the audit log | ✓ | ✓ | — | — |
| Rename the organization, change data retention, delete the organization | ✓ | — | — | — |
| Grant, change or remove the **owner** role | ✓ | — | — | — |

The exact permissions behind each role are in the [permission reference](../reference/permissions.md). The app shows only what your role allows; the server enforces the same rules on every request.

**Choosing roles.** Give *Member* to engineers who respond to incidents, *Viewer* to people who only need to look (managers, support, other teams), *Admin* to the people who set up applications and alerting, and keep *Owner* to two or three people.

## Add a member

1. Select **Add a member**.
2. Enter the **Email of their PulseOps account** and choose a **Role**.
3. Select **Add member**.

> [!NOTE]
> The person must **already have a PulseOps account** on this server: invitation emails are not available yet. Ask them to register first, then add them. Adding members is limited to 30 per hour per person.

They see the organization in their organization menu at once.

## Change a role

Choose the new role in the member's **Role** menu. Only an owner can make someone an owner, or change or remove an existing owner.

## Remove a member

Select **Remove** on the member's row, then **Remove member**. They lose access **immediately**: every request checks membership, so they cannot see anything more even if they still have the page open. Things they did stay (their comments, their name in incident timelines and in the audit log).

## Leave an organization

**Leave organization** at the top of the Team page removes you. You need to be added again to come back.

## The last owner

An organization always keeps at least one owner. The last owner cannot be removed, demoted or leave (`409 LAST_OWNER`); make someone else an owner first.

## Several organizations

One account can belong to several organizations, with a different role in each. Switch with the organization menu at the top of the app; create a new one with **New organization** in the same menu. Organizations share nothing: applications, keys, data, incidents and alerts are all separate.

## Related

- [Manage team changes](../workflows/manage-team-changes.md): joiners and leavers, step by step
- [Audit log](audit-log.md)
- [API reference: members](../reference/api-organizations.md#members)
