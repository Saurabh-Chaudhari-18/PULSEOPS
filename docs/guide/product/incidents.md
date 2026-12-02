# Incidents

An incident is a problem to work on. PulseOps opens incidents automatically from related anomalies, keeps them up to date while the problem develops, collects the evidence, proposes likely causes, and closes the loop when the problem goes away. Your team can also report incidents by hand.

## How incidents are opened

### Automatically, from anomalies

After every detection run (once a minute), new anomalies are grouped **by application**:

- If the application already has an **active automatic incident**, the new anomalies **join it**.
- Otherwise a new incident is opened when there are **at least two** new anomalies, or **one high or critical** anomaly. A single low or medium anomaly stays on the [Anomalies](anomalies.md) screen without opening an incident.

The incident's **severity** follows its worst linked anomaly. Its **title and summary** are written for you and kept up to date as anomalies join, **until a person acts on it**; from then on PulseOps leaves the wording alone.

- The **title** names the kind of problem, in order of urgency (*Error rate increase*, *Traffic drop*, *Latency increase*, *Connection pool saturation*, *Traffic spike*), and where: one or two service names, or *N services*, plus *with slow database* when the database is involved. For example: *Error rate increase on payment-service and order-service with slow database*.
- The **summary** lists every linked anomaly, worst first: `- [critical] payment-service: Database p95 3000 ms is far above its usual 22 ms (138.2x) …`.

### By hand

Problems PulseOps cannot see (a customer report, a failing third party, a security event) are incidents too. On **Respond → Incidents**, select **Report an incident**:

| Field | |
|---|---|
| **What is happening?** | The title, for example *Checkout page returns errors for some customers* |
| **Project** | The application affected |
| **Service (optional)** | A specific service, or *Not specific* |
| **Severity** | Critical, high, medium or low |
| **Details (optional)** | The summary |

Manual incidents are never resolved automatically.

## Lifecycle

```text
                ┌──────────── Acknowledge ───────────┐
                │                                    ▼
   ┌──────┐  Start investigating  ┌──────────────┐ ◄──► ┌──────────────┐
   │ Open │ ────────────────────► │ Investigating│      │ Acknowledged │
   └──────┘                       └──────────────┘      └──────────────┘
      │ ▲                                │                     │
      │ └────────── Reopen ─────┐        ▼                     ▼
      │                      ┌──────────┐ ◄────── Resolve ─────┘
      └────── Resolve ─────► │ Resolved │
                             └──────────┘ ── Close ──► ┌────────┐
                                                       │ Closed │ (final)
                                                       └────────┘
```

| Status | Means | Buttons offered |
|---|---|---|
| **Open** | Nobody has picked it up yet | **Acknowledge**, Start investigating, Resolve |
| **Acknowledged** | Someone has seen it and owns it | **Resolve**, Start investigating |
| **Investigating** | Someone is actively working on it | **Resolve**, Mark acknowledged |
| **Resolved** | The problem is over | **Close**, Reopen |
| **Closed** | Done and reviewed; cannot change any more | — |

Acknowledging and resolving record the time, which feeds *time to acknowledge* and *time to resolve* in [Analytics](analytics.md). **Resolve** asks for optional **resolution notes**: what fixed it. Write them; [similar-incident search](root-cause-analysis.md#similar-past-incidents) shows them the next time something like this happens. Reopening clears the resolution.

### Automatic resolution

When **every** linked anomaly has ended (recovered or dismissed), PulseOps adds an *anomalies recovered* event to the timeline, and an incident that is still **Open** is resolved automatically with the note *Automatically resolved: all related anomalies recovered.*

An incident someone has acknowledged or is investigating is **not** resolved automatically; the person working on it decides. Use the *anomalies recovered* event as your cue.

## The incidents list

**Respond → Incidents** lists incidents that were active at any time in the period, newest first.

- **Status**: *Active* (open, investigating and acknowledged; the default), one status, or *All*.
- **Minimum severity**, application and service (a service matches if it is the incident's service or the service of any linked anomaly).
- Columns: **Severity**, **Incident** (title, application, automatic or manual), **Status**, **Assignee**, **Detected**.

The red number beside **Incidents** in the sidebar is the number of active incidents, refreshed every minute.

## An incident's page

| Section | What it holds |
|---|---|
| **Header** | Title, severity, status, and the actions allowed from the current status |
| **Summary** | What happened, in words |
| **Root cause analysis** | Ranked hypotheses with confidence, observations, counter-evidence and steps; similar past incidents. See [Root cause analysis](root-cause-analysis.md) |
| **Linked anomalies** | Each anomaly's severity, *What changed*, *Observed*, *Usual* and status |
| **Evidence** | Telemetry of the affected services for the incident's period, in four tabs: **Slowest traces**, **Failing traces**, **Warnings and errors** (log lines), **Slowest statements** (database statements by p95, with calls and share of time) |
| **Comments** | Notes from the team; **Add a comment** |
| **Details** | **Severity** and **Assignee** (any active member), editable |
| **Timeline** | Everything that happened, oldest first |

The evidence period runs from five minutes before the first anomaly's window until the incident was resolved (or now). Up to 50 log lines, 10 slowest traces, 10 failing traces and 10 slowest statements are shown; each links to the trace or the database view.

### The timeline

Every change is recorded with who made it (*PulseOps* for automatic events):

| Event | When |
|---|---|
| Created | The incident was opened (automatically or by a person) |
| Anomaly linked | An anomaly joined |
| Anomalies recovered | Every linked anomaly ended |
| Status changed | Acknowledged, investigating, resolved, reopened, closed |
| Severity changed | By a person, or because a worse anomaly joined |
| Assigned / unassigned | |
| Edited the title or summary | |
| Comment added / deleted | A deleted comment leaves this event behind |
| Recommendation added | The leading root-cause hypothesis changed |

Changes are also written to the organization's [audit log](../admin/audit-log.md).

## Who can do what

| | Owner | Admin | Member | Viewer |
|---|---|---|---|---|
| See incidents, evidence and analysis | ✓ | ✓ | ✓ | ✓ |
| Report, change status, assign, change severity, comment | ✓ | ✓ | ✓ | — |
| Run root-cause analysis again | ✓ | ✓ | ✓ | — |

You can delete only your own comments.

## Known limits

- **Grouping is by application and time.** Two unrelated problems in one application at the same time share one automatic incident; a problem that spreads across two applications opens two incidents. Use the linked anomalies and the analysis to tell them apart.
- **Evidence is read live.** Once raw telemetry passes its [retention](../admin/data-retention.md) period, an old incident's evidence lists become empty. The anomalies, analysis, timeline, comments and notes remain; incidents are never deleted by retention.
- **Automatic resolution needs detection.** While the ML service is down, incidents are not auto-resolved either.

## Related

- [Respond to an incident](../workflows/respond-to-an-incident.md): the whole job, step by step
- [Alerts](alerts.md): get notified when an incident opens
- [API reference: incidents](../reference/api-intelligence.md#incidents)
