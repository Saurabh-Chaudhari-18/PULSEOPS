# Alerts

Alert rules watch your services every minute and notify you when a condition you chose is met, and again when it recovers. They complement [anomaly detection](anomalies.md): anomalies find *unusual* behaviour on their own; alert rules enforce the *limits you care about*, such as "checkout p95 must stay under one second".

**Respond → Alerts** has three tabs: **History**, **Rules** and **Channels**. Everyone can read them; owners and admins can change rules and channels.

## Channels: where notifications go

Create channels first, then attach them to rules. **Channels → New channel**:

| Type | Target | What is sent |
|---|---|---|
| **Email** | One email address (for a team, use a group or list address) | A plain-text email through the server's mail settings ([Email](../self-hosting/email.md)) |
| **Slack** | A Slack *incoming webhook* URL (`https://hooks.slack.com/services/…`) | A message with the alert text |
| **Webhook (JSON)** | Any HTTPS URL | A JSON document (below), for PagerDuty-style tools, chat bots or your own automation |

- Webhook and Slack addresses must use **HTTPS**. PulseOps refuses addresses that point at private, loopback, link-local or cloud-metadata networks, and does not follow redirects.
- After saving, the list shows a webhook's address only as `https://host/…`, because webhook paths often contain secrets.
- **Send test** sends a test message now and tells you whether it was delivered and, if not, why. Limited to 10 tests per hour per organization.
- The list shows each channel's last delivery and whether it succeeded, so a broken channel does not go unnoticed.

## Rules: what to watch

**Rules → New rule** opens a form that reads like a sentence: *Alert when* **Server error rate** *is* **above** **5%** *measured over* **5 min** *for* **payment-service**.

| Field | Options |
|---|---|
| **Name** | For example *Checkout errors* |
| **Alert when** | The measure (table below) |
| **Condition** | Above, at or above, below, at or below |
| **Threshold** | In the measure's unit |
| **Measured over** | 1, 5, 10, 15, 30 or 60 minutes, 6 or 24 hours |
| **Services** | One service, or *Every service* (each service is judged separately) |
| **Minimum requests in the window** | Default 20. Below this the rule does not judge, so a quiet period never fires or clears it |
| **Severity** | Critical, high (default), medium or low, shown in notifications. For *Incident opened* this field is **Incidents at or above** |
| **Notify** | Tick the channels to send to. With no channels, alerts appear in the history only |
| **Also notify when it recovers** | On by default |
| **Rule is on** | Switch a rule off without deleting it |

### Measures

| Measure | Unit | Fires when… |
|---|---|---|
| **Server error rate** | % | The share of 5xx answers crosses the threshold |
| **Availability** | % | The share of requests *not* answered 5xx crosses it (use *below*, for example below 99.5%) |
| **p95 latency**, **p99 latency**, **Average latency** | ms | Latency crosses it |
| **Request rate** | req/s | Traffic crosses it (use *below* to catch traffic that stops) |
| **Database p95** | ms | The service's database p95 crosses it |
| **No requests at all** | — | A service that has sent data before receives **no** requests in the window |
| **Incident opened** | — | An incident at or above the rule's severity opens (no threshold or window) |
| **SLO burn rate** | × | An [SLO](service-levels.md) spends its error budget at least this many times too fast over the window **and** over a twelfth of it (at least 5 minutes). Choose the SLO instead of services. |

The rule list shows each rule in words (*p95 latency above 1000 ms over 5 min*), its scope, channels, whether it is **firing** or **Quiet**, and when it was last evaluated.

## How evaluation works

- Every minute, each enabled rule is evaluated on whole minutes of data over its window.
- When the condition becomes true, an **alert** starts **firing** and every channel is notified once.
- While it stays true nothing more is sent; the alert's latest value is updated.
- When it becomes false, the alert is **resolved** and, if *Also notify when it recovers* is on, the channels are told.
- Because data is evaluated by the minute, an alert fires **up to about two minutes** after the condition starts.

Failed deliveries are retried on later runs, up to **3 attempts within 24 hours**. Every attempt is recorded.

## History

**History** lists alerts newest first: the rule, the service or incident, state (*Firing* or *Recovered*), severity, observed value and threshold, when it started and ended, and every delivery with its channel, whether it was a firing or recovery message, its status, attempts and error. Filter by state (*All alerts*, *Firing*, *Recovered*), rule and service. Below, **Notifications** shows the most recent deliveries, including tests.

## What notifications say

| | Firing | Recovered |
|---|---|---|
| **Subject** | `[PulseOps] HIGH: Payment errors above 5% on payment-service` | `[PulseOps] Resolved: Payment errors above 5% on payment-service` |
| **Message** | `Server error rate 21.9% > 5% over 5 min on payment-service` | `Server error rate back to 0.4% (alert at > 5%) on payment-service` |

The body adds when it started (and, when recovered, when it ended and after how many minutes) and a link that opens the service, the incident or the alerts page. For *Incident opened* rules the subject names the incident. Email and Slack receive the subject and the body; webhooks receive JSON:

```json title="POST to your webhook"
{
  "type": "alert.firing",
  "subject": "[PulseOps] HIGH: Payment errors above 5% on payment-service",
  "text": "Server error rate 21.9% > 5% over 5 min on payment-service\nStarted: 2026-12-01 09:06 UTC\nOpen in PulseOps: https://pulseops.example.com/o/…/services/…",
  "rule": { "id": "…", "name": "Payment errors above 5%", "metric": "error_rate", "operator": "gt",
            "threshold": 5.0, "windowSeconds": 300, "severity": "high" },
  "service": { "id": "…", "name": "payment-service" },
  "value": 21.9,
  "message": "Server error rate 21.9% > 5% over 5 min on payment-service",
  "startedAt": "2026-12-01T09:06:00Z",
  "resolvedAt": null,
  "url": "https://pulseops.example.com/o/…/services/…"
}
```

`type` is `alert.firing`, `alert.resolved` or `alert.test`; `service` or `incident` (`{id, title}`) is present depending on the rule. Headers include `X-PulseOps-Event` and `User-Agent: PulseOps-Alerts/1.0`. Any 2xx answer counts as delivered; anything else is retried. Requests time out after 5 seconds by default (`PULSEOPS_WEBHOOK_TIMEOUT`). Links use `PULSEOPS_PUBLIC_URL`.

> [!WARNING]
> Webhooks are not signed yet, so a receiver cannot prove a request came from PulseOps. Use a URL with a hard-to-guess secret path, and treat the message as a notification, not a command.

## Good rules to start with

| Rule | Why |
|---|---|
| *Incident opened*, severity **high**, to your on-call channel | One rule that covers everything detection finds |
| *Server error rate above 5% over 5 min*, every service | Hard failures |
| *p95 latency above* your target *over 10 min*, for user-facing services | Your promise to users |
| *No requests at all over 5 min*, for critical services | A service that silently stopped receiving traffic |
| *Availability below 99.5% over 1 h*, for your most important service | A slower-moving reliability signal |
| *SLO burn rate*: the recommended pair on your most important [SLO](service-levels.md) | Pages early for fast burns, warns about slow leaks, and stops soon after it's over |

The [Set up on-call alerts](../workflows/set-up-on-call-alerts.md) workflow walks through it.

## Related

- [API reference: alerts](../reference/api-alerts-analytics.md#alerts)
- [Configuration](../self-hosting/configuration.md): evaluator and webhook settings
