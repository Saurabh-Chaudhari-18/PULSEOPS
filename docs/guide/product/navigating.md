# Finding your way around

How the PulseOps app is laid out, and the controls that work the same on every screen.

## The layout

```text
┌──────────────┬────────────────────────────────────────────────────────────┐
│ PulseOps     │ Acme Payments ⇅  Owner          [ Search      Ctrl K ] (AB)│
│              ├────────────────────────────────────────────────────────────┤
│ Observe      │                                                            │
│  Overview    │  Page title                                                │
│  Services    │  One sentence on what this page shows                      │
│  …           │                                                            │
│ Respond      │  [15 min][1 hour][6 hours][24 hours][7 days]   filters     │
│  Anomalies 2 │                                                            │
│  Incidents 1 │  content                                                   │
│  …           │                                                            │
│ Insights     │                                                            │
│ Set up       │                                                            │
└──────────────┴────────────────────────────────────────────────────────────┘
```

### Sidebar

Screens are grouped by what you are doing:

| Group | Screens |
|---|---|
| **Observe** | [Overview](overview.md), [Services](services.md), [API monitoring](api-monitoring.md), [Database monitoring](database-monitoring.md), [Logs](logs.md), [Errors](errors.md), [Traces](traces.md), [Dependency map](dependency-map.md) |
| **Respond** | [Anomalies](anomalies.md), [Incidents](incidents.md), [Root cause analysis](root-cause-analysis.md), [Alerts](alerts.md) |
| **Insights** | [Service levels](service-levels.md), [Analytics](analytics.md), [Replay](replay.md) |
| **Set up** | [Applications](../admin/applications.md), Integrations, [Team](../admin/team-and-roles.md), Settings |

The sidebar shows only the screens your role can open. Two live counts sit beside the menu items and refresh every minute: a **red count** on **Incidents** (incidents active right now) and a **grey count** on **Anomalies** (anomalies still open). A count reads `50+` when there are more than one page of them.

On narrow screens the sidebar folds into the menu button at the top left.

### Top bar

- **Organization menu** (the organization's name, with your role beside it): switch to another organization you belong to, or create a **New organization**.
- **Search**: opens quick search (see below).
- **Account menu** (your initials): your name and email, **Account settings** and **Sign out**.

## Quick search

Press <kbd>Ctrl</kbd> <kbd>K</kbd> (<kbd>⌘</kbd> <kbd>K</kbd> on a Mac), or <kbd>/</kbd> when you are not typing in a field, or select the search box. Type part of the name of:

- any **screen**, including words people use for it (`sql` finds Database monitoring, `rca` finds Root cause analysis, `members` finds Team);
- any active **service** (`pay` finds `payment-service`);
- any **application**.

Use <kbd>↑</kbd> <kbd>↓</kbd> to move, <kbd>Enter</kbd> to open and <kbd>Esc</kbd> to close. Every word you type must match, so `shop pay` finds `payment-service` in the Shop application.

## Time range

Monitoring screens show one period, chosen with the buttons above the content: **15 min**, **1 hour** (default), **6 hours**, **24 hours** or **7 days**. All periods end now.

- The range is stored in the page address (`?range=6h`), so a link you send shows the same period, and the browser's back button restores the previous one.
- Ranges up to 6 hours refresh every minute; longer ones every five minutes. You never need to reload the page.
- Chart resolution follows the range: one point per minute for short ranges, up to one point per hour or day for long ones, so a chart never has more than about 360 points.

## Charts

- Missing data is a **gap**, never drawn as zero. A minute with no requests shows `0` requests and no latency, because there was nothing to measure.
- **Deployments** appear as dashed vertical lines on a service's charts, labelled with the version.
- Every chart has **Show table** below it, which shows the same numbers as a table for exact values and for screen readers. **Show chart** switches back.
- Hover over a chart to see the values at that moment.

## Health and colour

PulseOps never uses colour alone. Every status is also written out: *Healthy*, *Warning*, *Critical*, *No data* for services; *Low*, *Medium*, *High*, *Critical* for severities; and each health status comes with its reasons, such as *5xx rate 6.2% ≥ 5%*.

## Filters and lists

- Filters you choose (status, severity, service, search text) are kept in the page address like the time range.
- Long lists (logs, traces, anomalies, incidents, alert history) load newest first with **Load more** at the bottom.
- Lists that can be sorted (endpoints, statements) have a sort menu above them.

## Several tabs and windows

You can keep PulseOps open in several tabs. Signing out in one tab signs you out in all of them at once and clears the data they were showing; signing in in one tab signs the others in too. If someone else signs in on the same browser, every tab drops the previous person's data.

## When something goes wrong

- **Offline.** A notice appears under the top bar while your computer has no network connection. Data refreshes by itself when it returns.
- **A screen fails to load.** You see *This screen hit a problem* with a **Reload** button, and the sidebar keeps working, so you can go elsewhere.
- **PulseOps was updated while your tab was open.** You see *PulseOps has been updated* with a **Reload** button.
- **Your session ended** (for example, you changed your password elsewhere). You are taken to the sign-in page.

## Accessibility

- **Skip to main content** is the first thing the keyboard reaches on every page.
- When you open another screen, keyboard focus moves to its content and screen readers announce the new page's title.
- The browser tab's title always names the screen and organization, for example *Incidents · Acme Payments · PulseOps*.
- Every chart has a table view; every status has words.
