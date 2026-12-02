# Set up on-call alerts

Build an alerting setup that wakes someone for real problems and stays quiet otherwise. It takes about fifteen minutes and needs the **owner** or **admin** role.

## The principle

Alert on **what users feel**, not on every number that moves. Three kinds of rule cover most needs:

1. **Incidents.** Anomaly detection already watches every service against its own baseline. One rule forwards what it finds.
2. **Hard limits** you've promised: an error rate, a latency target.
3. **Silence.** A service that stops receiving traffic raises no errors, so it needs its own rule.

## 1. Check that email can be sent

Email channels use the server's mail settings. If your installation has no SMTP server configured, email alerts can't be delivered; use Slack or a webhook, or ask your administrator to set up [email](../self-hosting/email.md).

## 2. Create the channels

**Respond → Alerts → Channels → New channel**.

| Channel | Type | Address |
|---|---|---|
| *On-call* | Webhook (JSON) or Slack | Your paging tool's incoming webhook, or the on-call Slack channel's incoming webhook |
| *Team* | Slack or Email | The team's channel, or a group email address |

Select **Send test** on each and confirm the message arrived **where the on-call person will see it at 3 a.m.**, not just in a channel nobody reads.

> [!NOTE]
> Webhook and Slack addresses must be HTTPS and on the public internet. Addresses in private networks are refused unless your administrator allows them ([Configuration](../self-hosting/configuration.md)).

## 3. Create the rules

**Rules → New rule** for each row:

| Name | Alert when | Condition and threshold | Measured over | Services | Notify | Severity |
|---|---|---|---|---|---|---|
| Incident opened | **Incident opened** | | | | On-call | **Incidents at or above**: high |
| Errors | **Server error rate** | above 5% | 5 min | Every service | On-call | high |
| Checkout slow | **p95 latency** | above 1000 ms | 10 min | Your customer-facing service | Team | medium |
| Checkout silent | **No requests at all** | | 5 min | Your customer-facing service | On-call | critical |
| Availability | **Availability** | below 99.5% | 60 min | Your most important service | Team | medium |

Leave **Also notify when it recovers** on, so the on-call person knows when to stand down.

### Choosing thresholds

- Look at the service's **Performance** tab over the **last 7 days** and set the latency threshold comfortably above its normal p95, so normal peaks don't fire.
- Keep **Minimum requests in the window** at 20 or more. On a quiet service a single failed request out of three is a 33% error rate, and that's not worth waking anyone for.
- Longer windows (10–15 minutes) give fewer, more certain alerts; shorter ones (1–5) are faster but noisier.

### Better still: an SLO with burn-rate alerts

For your most important journey, replace the threshold rules with a [service level objective](../product/service-levels.md): **Insights → Service levels → New SLO** (for example *POST /api/checkout succeeds 99.5% over 30 days*), then **Add the recommended alerts** on its page with the on-call channel. The fast-burn alert pages when the budget would be gone in about two days; the slow-burn one warns about steady leaks. Short blips that cost little budget no longer wake anyone.

## 4. Tune sensitivity if needed

If anomaly detection opens incidents you don't care about (a regular nightly batch, an office-hours traffic ramp), your administrator can lower `PULSEOPS_ANOMALY_SENSITIVITY` to `low`. Members can **Dismiss** a one-off anomaly; dismissals are audited.

Raise the *Incident opened* rule's severity to **critical** instead if you only want to be woken for the worst.

## 5. Test the whole path

The [demo data](../get-started/demo-data.md) script can create a staging-like application with a bad deploy, a supplier outage and a traffic drop. Run it against a test installation and check:

- [ ] The *Errors* rule fires within about two minutes of the bad deploy.
- [ ] An incident opens and the *Incident opened* rule notifies on-call.
- [ ] Recovery messages arrive after the fix.
- [ ] **History** shows each delivery as delivered, with no errors.

## Keep it healthy

- Review **Alerts → History** monthly. A rule that fired often and nobody acted is noise: raise its threshold, widen its window, or delete it.
- Switch a rule off with **Rule is on** during planned maintenance instead of deleting it.
- If deliveries fail, **History** shows the error for each attempt. Failed deliveries are retried up to 3 times within 24 hours.

## Related

- [Alerts](../product/alerts.md): every measure, the message formats and the webhook payload
- [Respond to an incident](respond-to-an-incident.md)
