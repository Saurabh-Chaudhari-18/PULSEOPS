# Respond to an incident

What to do from the moment an alert reaches you until the incident is closed. The steps are in the order that gets customers back to normal fastest: own it, understand the impact, find the cause, fix, then record what you learned.

## 1. Acknowledge

Open the link in the alert (*Open in PulseOps*), or **Respond → Incidents** and the incident at the top.

Select **Acknowledge**. It tells the rest of the team someone owns it, stops duplicate effort, and records your *time to acknowledge* for [Analytics](../product/analytics.md). If someone else should own it, set the **Assignee** under **Details**.

> [!TIP]
> If you will be working on it for a while, select **Start investigating** as well. The status then tells everyone it's being actively worked, not just seen.

## 2. Understand the impact

Read the incident from the top:

1. **Summary and title.** *Error rate increase on payment-service and order-service* tells you what moved and where.
2. **Linked anomalies.** Each one with *Observed* and *Usual*. An error rate of 21.9% against a usual 0.3% is customer-facing; a p95 of 410 ms against 300 ms may not be.
3. **Severity.** Adjust it under **Details** if detection got it wrong. Severity drives who gets notified by *Incident opened* rules.

Answer two questions before you dig in: **who is affected** (which endpoints, which share of requests) and **is it getting worse**. The service's **Performance** tab answers both in seconds.

## 3. Read the root-cause analysis

The **Root cause analysis** section ranks up to four hypotheses. Start with the first:

- **Confidence** says how strongly the evidence points to it: *likely* (0.7 or more), *possible*, *weak*.
- **Observations** are the measured facts behind it, before and after.
- **Against** is what doesn't fit. Read it; it is often what tells two hypotheses apart.
- **Steps** are what to check to confirm it.

Then look at **Similar past incidents**. If one matches, its **resolution notes** may tell you exactly what fixed it last time.

> [!NOTE]
> Analysis runs when the incident opens and again as anomalies join it. If the incident has grown since, select **Analyse again**.

## 4. Confirm with evidence

The **Evidence** tabs show the affected services' telemetry for the incident's period:

| Tab | Look for |
|---|---|
| **Failing traces** | Where in the request the error starts. Open one: the first failed span is usually the culprit. |
| **Slowest traces** | The longest bar without a long child is where time went. |
| **Warnings and errors** | A new error message that wasn't there before. Exception types point straight at code; **Observe → Errors** shows whether it's a new issue and which version brought it. |
| **Slowest statements** | One statement taking a large share of time: a missing index, a lock, a table scan. |

Common patterns:

| Leading hypothesis | Typical confirmation | Typical fix |
|---|---|---|
| Recent deployment | The problem starts minutes after the version marker | Roll back, then investigate |
| Slow database | One statement's p95 jumped; pool usage near maximum | Kill the blocking query, add the index, scale the database |
| Failing or slow dependency | Client spans to one dependency fail or slow down | Fail over, raise the timeout carefully, contact the provider |
| Connection pool exhaustion | *Pending* connections above zero; requests wait before any query runs | Fix the slow query holding connections; raise the pool only if the database can take it |
| Traffic surge | Request rate several times usual, then latency follows | Scale out, rate-limit the noisy client |
| Traffic drop | Requests fell sharply with no errors | Check what's in front of the service: load balancer, DNS, a client release |

## 5. Keep the team informed

Use **Add a comment** for what you found and what you're trying: *Rolled back payment-service to 2.4.0 at 10:42*. The **Timeline** records every status change and comment with who and when, so the review afterwards writes itself.

## 6. Fix and verify

After the fix, watch the service's charts for a few minutes. Wait until:

- the measure is back near its usual value, and
- the linked anomalies show *Recovered* (they recover after 10 minutes without recurrence).

If all linked anomalies recover while the incident is still **Open**, PulseOps resolves it by itself. Once you've acknowledged it, resolving is your call.

## 7. Resolve with notes

Select **Resolve** and write **resolution notes**: what the cause was and what fixed it, in a sentence or two. *Payment 2.4.1 read the card-network timeout as 0 s; rolled back to 2.4.0, fix in 2.4.2.* These notes are what [similar-incident search](../product/root-cause-analysis.md#similar-past-incidents) shows the next person.

## 8. Review and close

After the follow-up work is done (a test added, an alert tuned, a runbook updated), select **Close**. A closed incident can't change any more, so close only when you're done with it.

## Incidents PulseOps didn't detect

A customer complaint, a third-party outage, a security event: select **Report an incident** on **Respond → Incidents** and handle it the same way. Select **Analyse now** to run root-cause analysis on it too.

## Related

- [Incidents](../product/incidents.md): every field and status
- [Root cause analysis](../product/root-cause-analysis.md): how hypotheses are made
- [Investigate a slow endpoint](investigate-a-slow-endpoint.md)
