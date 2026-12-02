# Organization settings

The organization's name and description, its identifier, and deleting it.

**Set up → Settings** has three panels: **Organization**, **Data retention** and **Audit log**. This page covers the first; see [Data retention](data-retention.md) and [Audit log](audit-log.md) for the others.

## Name and description

The **Organization** panel shows the organization's identifier (its *slug*, such as `acme-payments-3f9a1c`) and when it was created. Owners can change the **Name** and **Description**.

The slug is generated when the organization is created and never changes. It is used to confirm deletion.

## Create another organization

Use **New organization** in the organization menu at the top of the app. You become its owner. Typical reasons: a separate organization per customer (if you run PulseOps for others), or a sandbox to try things without touching your real data.

## Delete an organization

Deleting is available to owners through the API only (no button yet), on purpose: it is rarely needed and cannot be undone from the app.

```bash
curl -X DELETE https://pulseops.example.com/api/v1/organizations/{orgId} \
  -H "Authorization: Bearer <access token>" -H "Content-Type: application/json" \
  -d '{"confirmSlug": "acme-payments-3f9a1c"}'
```

What happens:

- **Every member loses access immediately**, and the organization disappears from everyone's menu.
- Its raw telemetry and metrics keep expiring under the normal retention rules.
- Incidents, settings and the audit log stay in the database until an operator removes them (a soft delete). Ask your PulseOps operator if you need them erased.

## Related

- [Team and roles](team-and-roles.md)
- [API reference: organizations](../reference/api-organizations.md)
