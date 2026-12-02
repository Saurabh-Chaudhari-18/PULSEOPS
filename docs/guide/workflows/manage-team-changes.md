# Manage team changes

Joiners, movers and leavers: what to do in PulseOps so that the right people have access and nothing breaks when someone leaves. You need the **owner** or **admin** role (and **owner** for anything involving the owner role).

## Someone joins

1. Ask them to **create an account** on your PulseOps sign-in page, with their work email. (Invitation emails aren't available yet, so the account must exist before you can add them.)
2. **Set up → Team → Add a member**, enter their email, choose the role, **Add member**.
3. They see the organization straight away in their organization menu.

| They will | Role |
|---|---|
| Respond to incidents and comment | **Member** |
| Only look: managers, support, other teams | **Viewer** |
| Set up applications, keys and alerting | **Admin** |
| Run the organization | **Owner** (keep this to two or three people) |

If they will be on call, add them to whatever your alert channels point at (the paging tool, the Slack channel, the group email). PulseOps doesn't keep its own on-call rota.

## Someone changes role

Choose the new role in their **Role** menu on the Team page. The change applies on their next request; they don't need to sign out.

## Someone leaves

Work through the list on their last day.

1. **Remove them.** **Set up → Team**, **Remove** on their row, then **Remove member**. Access ends immediately, even in a page they still have open.
2. **If they were an owner**, make sure at least one other owner remains. The last owner can't be removed (`409 LAST_OWNER`).
3. **Reassign their incidents.** On **Respond → Incidents** with **Status** *Active*, change the **Assignee** of anything that was theirs.
4. **Check the alert channels.** An email channel with their personal address will keep sending to it. Change channels to group addresses.
5. **Rotate keys they handled.** Integration keys don't belong to people, so removing someone doesn't revoke anything. If they had keys on their own machine, or copied them by hand, rotate those keys ([Integration keys](../admin/integration-keys.md#rotate-a-key)).
6. **Their history stays.** Comments, timeline entries and audit entries keep their name; nothing they did is lost.

> [!NOTE]
> Removing a member removes them from **this** organization. Their PulseOps account still exists and may belong to other organizations. On a self-hosted installation, accounts can't yet be deleted from the app.

## Review access regularly

Once a quarter:

- **Set up → Team**: is everyone still here, and in the right role?
- **Audit log**, filter `member.`: who was added, changed or removed, and by whom.
- **Integration keys** on each application: revoke keys whose **Last used** is months ago.

## Related

- [Team and roles](../admin/team-and-roles.md)
- [Audit log](../admin/audit-log.md)
