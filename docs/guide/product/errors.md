# Errors

**Observe → Errors** collects every error your services report and groups them into **issues**: the same error, thrown from the same place, is one issue however many thousand times it happens. Each issue has a status, an owner, a trend, the versions it appeared in, and the raw occurrences with links to their traces.

## What becomes an issue

Every ERROR or FATAL line, from all three ways in:

| Source | Example |
|---|---|
| Exceptions recorded on spans | The Java agent records an uncaught `IllegalStateException` on the request's span |
| OpenTelemetry log records | `log.error("Payment failed", e)` in Logback, Python's `logging`, Winston… |
| REST `error` events | A script sends `{"type": "error", "errorType": "ImportFailed", …}` |

## How errors are grouped

| Kind | Grouped by |
|---|---|
| **An exception with a stack trace** | Its type and its top three **application** frames. Frames of the JDK, frameworks and libraries (Spring, Hibernate, Netty, Flask, `node_modules`…) are skipped, and line numbers are ignored, so moving code a few lines keeps the issue. Java, Kotlin, .NET, Node.js and Python stack traces are understood. |
| **An exception without a stack trace** | Its type and the shape of its message (numbers, ids and quoted values removed) |
| **A plain error line** | The logger that wrote it and the shape of its message |

So *Card 4111 declined for order 9812* and *Card 5500 declined for order 77* from the same place are one issue, while the same exception thrown from the refund code is another.

## The list

At the top: **Unresolved issues** seen in the period, **New issues** (first seen in the period), **Regressed** (came back after being resolved) and the number of **Error events**.

Use the **Unresolved / Resolved / Ignored / All** tabs, the time range, a service, the sort (**Most recent**, **Most events**, **Newest issues**) and the search box (type, message or place). Each issue shows:

- its **title** (exception type and message, or the error line), with a **New** or **Regressed** label;
- the **place**: the top application frame, such as `com.shop.payment.CardClient.charge`, or the logger;
- the service, the latest version it happened in, and who it is assigned to;
- a **trend**: 24 bars across the period;
- **Events** in the period, and in all;
- when it was **last** and **first** seen.

## An issue's page

| Part | Shows |
|---|---|
| **Header** | Title, type, service and place; **Resolve**, **Ignore** or **Reopen** |
| **Assignee** | Who owns it (any active member) |
| **Tiles** | Events in the last 7 days and in all; first and last seen; the versions it appeared in |
| **Events per hour** | The last 7 days |
| **Latest occurrence** | The newest message and full stack trace (**Copy stack trace**), and **Open its trace** |
| **Recent occurrences** | The 20 newest error lines of this issue still kept, each linked to its trace |

## Triage

Members, admins and owners can change an issue; viewers can read.

| Action | Effect |
|---|---|
| **Resolve** | Marks it fixed, recording who and when. If it happens again after that, it **reopens by itself** as a regression and shows a warning with the version it came back in. |
| **Ignore** | For known, harmless errors. It keeps being counted, but leaves the *Unresolved* tab and never reopens by itself. |
| **Reopen** | Back to unresolved. |
| **Assignee** | Gives it an owner; shown on the list. |

Every change is recorded in the [audit log](../admin/audit-log.md) as `error_issue.updated`.

> [!TIP]
> After a release, sort by **Newest issues** with the time range since the deploy: anything new there came with the release. The **Versions** tile shows the first version an issue appeared in.

## Make the most of it

- **Report `service.version`**: issues then show the versions they appeared and reappeared in.
- **Log exceptions with the exception**, not just its message (`log.error("…", e)`): the stack trace is what groups them well.
- **Export logs through OpenTelemetry** (the Java agent does by default), so error lines carry trace ids and link to their traces.

## Limits

- Grouping is a heuristic: one problem reached through very different code paths can become two issues, and two problems with identical top frames one.
- Issues are per service; the same exception in two services is two issues.
- Counts of who was affected (users, sessions) aren't available.
- Raw occurrences follow log retention (7 days by default); the issue, its counts and its sample stay longer. See [Data retention](../admin/data-retention.md).

## Related

- [Logs](logs.md) and [Traces](traces.md)
- [Service levels, errors and replay API](../reference/api-reliability.md#error-tracking)
