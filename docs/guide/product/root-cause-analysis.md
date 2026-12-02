# Root cause analysis

For every incident, PulseOps compares what the affected services did **during** the problem with what they did **just before** it, and ranks up to four possible causes. Each one comes with the numbers that support it, the observations that argue against it, and the steps to confirm it.

> [!IMPORTANT]
> A hypothesis is a well-supported lead, not a verdict. PulseOps never marks a cause as confirmed: that is your job, and the suggested steps are how you do it.

## What an analysis looks like

```text
Root cause analysis                                            [ Analyse again ]
Most likely: Deployment of version 2.5.0

  Deployment of version 2.5.0                       payment-service      likely 0.75
  payment-service started running version 2.5.0 (previously 2.4.0) 3 minutes before
  the problem began.
    ✓ Version 2.5.0 was first reported by the service at 09:03 UTC, 3 minutes before…
    ✓ Server errors rose from 0.0% to 21.9%.
    ✓ Request p95 rose from 322 ms to 3,007 ms.
    Steps: Compare version 2.5.0 with 2.4.0 … Roll back to 2.4.0 if the impact is serious…

  Slow database queries                              payment-service      likely 0.9
    ✓ Database p95 rose from 22 ms to 3,000 ms.
    ✓ One statement dominates: SELECT id, status, amount FROM payments WHERE … (91% of database time)
    ✓ The connection pool filled up, consistent with connections held by slow statements.
    Evidence: trace 4bf92f35…   statement SELECT … FROM payments …

  Database connection pool exhaustion                payment-service      possible 0.6
  …
Similar past incidents
  Latency increase on payment-service with slow database      similarity 0.41
  Resolution notes: "Added index on payments(order_id); rolled back 2.3.0"
```

Each hypothesis shows:

| Part | Meaning |
|---|---|
| **Title and service** | The suspected cause and where |
| **Confidence** | 0 to 0.9, with a word: **likely** (0.7 or more), **possible** (0.45 or more), **weak** (below 0.45). Never 1.0 |
| **Summary** | The cause in one sentence |
| **Observations** | The measured facts that support it, with before → after numbers |
| **Against** | Facts that argue against it, for example *Request latency did not rise, so users may not be affected* |
| **Steps** | What to check to confirm or rule it out |
| **Evidence** | Example traces, the statement, the log message or the dependency it is about, linked |

Only hypotheses with confidence **0.25 or more** are shown, at most four, best first. When nothing reaches that, a single *No single cause stands out* hypothesis lists what changed and general steps.

## How it works

1. **The period.** From five minutes before the first anomaly's window until the incident was resolved (or now): at least 10 minutes, at most 6 hours.
2. **The baseline.** The same length of time just before the period (at least 30 minutes, at most 6 hours).
3. **Signals.** For every affected service, in both windows: request rate, p95 and server errors; database p95, errors, share of request time and the top statement; connection-pool peak and waiting requests; outgoing calls per dependency (calls, errors, p95); new error log patterns (messages grouped with numbers and IDs removed); CPU and heap peaks; and deployments.
4. **Rules.** Ten evidence rules (plus a fallback) turn those signals into hypotheses with a confidence: each starts from a base value and adds or subtracts weight for supporting or opposing observations.
5. **Similar incidents.** The incident's text is compared with resolved and closed incidents of the last year.

The full rule list with conditions and weights is in [Root-cause rules](../reference/rca-rules.md). In short:

| Hypothesis | Raised when |
|---|---|
| Slow database queries | Database p95 at least doubled (by 50 ms or more) and is 100 ms or more |
| Database connection pool exhaustion | Pool 90% or more used, or requests waited for a connection |
| Database errors | At least 5 failed database calls and the failure rate tripled |
| Slow downstream dependency | An outgoing call's p95 at least doubled (by 100 ms or more) to 200 ms or more |
| Failing downstream dependency | An outgoing call failed at least 5 times and 10% or more of the time |
| Application errors | Server errors at least tripled (by 1 point or more), with the new error message when one appears in the logs |
| Traffic surge beyond capacity | Traffic at least doubled |
| CPU saturation / Memory pressure | CPU peaked at 85% or more, or heap at 90% or more of its limit |
| Traffic stopped reaching the service | Traffic fell by half or more from at least 0.2 req/s |
| Deployment of version X | A deployment from 60 minutes before to 15 minutes after the problem began |

## When analysis runs

- **Automatic incidents** are analysed when they open, and again whenever they gain anomalies (at most every five minutes).
- **Anyone who can manage incidents** can select **Analyse now** (first time) or **Analyse again** on the incident page, for example after more data arrived, or for a manual incident.
- Each time the leading hypothesis changes, a *recommendation added* event appears in the incident's timeline.

## Similar past incidents

Below the hypotheses, PulseOps lists up to three **resolved or closed** incidents from the last year whose title, summary, measures and causes resemble this one (TF-IDF cosine similarity of at least 0.2), with the words they share and their **resolution notes**.

This is why resolution notes matter: *"Added the missing index on payments(order_id)"* written today is the first thing the next person sees when it happens again.

## The Root cause analysis screen

**Respond → Root cause analysis** lists incidents (*Active incidents*, *Resolved* or *All*) with their leading hypothesis, so you can see the likely cause of everything in progress at a glance. Open an incident for the evidence and the steps.

## Getting the best analysis

- **Report `service.version`** or announce deployments: the deployment rule is often the fastest path to a fix.
- **Instrument outgoing calls** and set `peer.service`: dependency rules need client spans.
- **Export logs through OpenTelemetry**: new error patterns and their example traces come from logs.
- **Export JVM and pool metrics** (the Java agent does by default): saturation and pool rules need them.

## Limits

- Hypotheses are about the services that send telemetry. A cause outside them (a database server, an external API) appears indirectly, as a slow or failing dependency or database.
- Confidence weights are hand-chosen and tested against known scenarios, not calibrated on a large set of real incidents. Treat 0.75 vs 0.6 as "both worth checking", not as a precise ranking.

## Related

- [Respond to an incident](../workflows/respond-to-an-incident.md)
- [Root-cause rules](../reference/rca-rules.md)
- [API reference: analysis](../reference/api-intelligence.md#root-cause-analysis)
