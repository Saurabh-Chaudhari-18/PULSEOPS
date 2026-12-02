# Database monitoring

How much time a service spends in its databases, which statements cost it, which calls were slow or failed, and how full its connection pool is.

Open it two ways: **Observe → Database monitoring** (with a service selector at the top), or a service's **Database** tab. Both show the same content.

## Where the data comes from

PulseOps builds database statistics from the database spans your service already produces. The OpenTelemetry Java agent creates one for every JDBC call; other OpenTelemetry instrumentations do the same for their database clients. Any span with a `db.system` (or `db.system.name`) attribute counts as a database call.

> [!IMPORTANT]
> **Values are never collected.** Before a statement is stored, every literal is replaced by `?`, `IN (…)` lists are collapsed and cut-off literals are hidden, so `SELECT * FROM orders WHERE id = 42 AND email = 'a@b.com'` is stored as `SELECT * FROM orders WHERE id = ? AND email = ?`. What you see is the *shape* of each statement.

## Tiles

| Tile | Meaning |
|---|---|
| **Database health** | Healthy, Warning or Critical, with the reason (thresholds below) |
| **Calls** | Database calls in the period and per second |
| **p95 duration** | 95% of calls were faster than this |
| **Slow calls** | Calls slower than the slow threshold (500 ms) |
| **Failed calls** | Share and number of calls that returned an error |

Database health uses its own thresholds, stricter on latency than request health because a database call is only part of a request:

| Health | When |
|---|---|
| Critical | Failed calls ≥ 5%, or p95 ≥ 1,000 ms |
| Warning | Failed calls ≥ 1%, or p95 ≥ 200 ms |
| Healthy | Below both |

## Charts

| Chart | Lines |
|---|---|
| **Call duration** | p50, p95 and p99 of individual calls |
| **Calls** | Calls per second |
| **Connection pool** | Connections *In use* and the pool's *Maximum*, when the service reports pool metrics |

Durations are exact percentiles over individual calls, not estimates.

The connection pool chart needs pool metrics: HikariCP reports them through the OpenTelemetry Java agent (`db.client.connection.count` with state used/idle, `db.client.connection.max`, `db.client.connection.pending_requests`; the older `db.client.connections.*` names work too). When *In use* touches *Maximum*, requests are queueing for a connection.

## Statements

Every statement shape with its database system and operation, calls, failed and slow calls, total time, **share of database time**, average and p50/p95/p99/max duration, and when it last ran.

- **Filter statements or tables** narrows the list by text in the statement or the table name.
- Sort by **Most total time** (the default, and usually the best place to start), **Slowest (p95)**, **Most calls**, **Most slow calls** or **Most errors**.
- **Select a statement** to focus the charts on it, as with endpoints.

> [!TIP]
> *Share of database time* tells you where optimisation pays off. A statement that takes 2 ms but runs 50,000 times can cost more than one that takes 400 ms twice. Sort by total time first, then look at p95.

## Slow calls and failed calls

Below the statements, individual calls: by default every call slower than 500 ms, slowest first. Switch on **Failed calls only** to see the most recent failures instead, with their error message.

Each call shows when it ran, how long it took, its statement and a link to its **trace**, so you can see the request it belonged to and everything else that request did.

## What to do with what you find

| You see | Likely cause | Next step |
|---|---|---|
| One statement's p95 jumped; others unchanged | A plan change, a missing index, a lock, a bigger table | Run `EXPLAIN (ANALYZE, BUFFERS)` on it; check recent migrations and [deployments](deployments.md) |
| All statements slower at once | The database server is busy, or the network to it | Check the server's CPU, I/O and connections |
| Pool *In use* at *Maximum* | Connections held too long (slow statements, long transactions, leaks) or too much concurrency | Fix slow statements first; then check leaks; raise the pool size only if the database can take it |
| Failed calls rising | Timeouts, deadlocks, constraint violations, connectivity | Read the error messages in **Failed calls only**; open a failing trace |

When an incident involves the database, [root cause analysis](root-cause-analysis.md) checks these same signals and may propose *Slow database queries*, *Database connection pool exhaustion* or *Database errors*.

## Limits

- Error messages are stored as the driver reports them (with secrets and card numbers scrubbed). Some databases include the offending value in constraint-violation messages, such as a duplicate key.
- Statistics are computed from individual calls when you open the screen; very long periods over very busy services can take a few seconds.

## Related

- [Investigate a slow endpoint](../workflows/investigate-a-slow-endpoint.md)
- [API reference: database monitoring](../reference/api-telemetry.md#database-monitoring)
