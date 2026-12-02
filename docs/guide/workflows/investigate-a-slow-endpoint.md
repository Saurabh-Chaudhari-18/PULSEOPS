# Investigate a slow endpoint

Someone says *checkout is slow*, or an alert on p95 latency fired. This walk-through narrows it from "slow" to one line of code or one query, using four screens in order.

## 1. Find the endpoint and the shape of the slowness

Open **Observe → API monitoring**, choose the service, and set the time range to cover the problem and some normal time before it (the last 6 hours is a good start).

Sort **Endpoints** by **Slowest (p95)**, and select the endpoint to focus the charts on it. Then read the **Latency** chart:

| What the chart shows | What it usually means |
|---|---|
| p95 and p99 rose, p50 flat | Some requests are slow: one code path, one customer, one slow dependency call, lock waits |
| p50, p95 and p99 all rose together | Everything got slower: a shared resource (database, CPU, a dependency every request uses) |
| The rise starts at a deployment marker | The new version. Compare with the previous version's numbers before going further. |
| Latency rose when **Throughput** rose | Load: the service or something behind it is near capacity |
| Latency is slow and flat all along | Not a change, just a slow endpoint. Same steps, no urgency. |

## 2. Open a slow trace

Go to **Observe → Traces**, filter by the **Service**, type the route into **Operation**, set **Min ms** to roughly the p95 you saw, and choose **Slowest first**.

Open the top trace and read the timeline:

1. Find the **longest bar that has no long child**. That span is where the time was spent; its parents only waited.
2. A long **database** span: note the statement and go to step 3.
3. A long **client** span to another service: open that service's part of the trace, and repeat from there.
4. A long client span whose child on the other side is short: time lost **between** the services. Think network, a queue in front of the server, or the HTTP connection pool.
5. A **gap** with no child spans: work inside the service that isn't instrumented, such as CPU-heavy code, lock waits or garbage collection.

Open two or three more slow traces. If they all point to the same span, you've found it. If they differ, the cause is shared (see step 4).

Below the timeline, **Logs written during this trace** often says why: a retry, a timeout, a fallback.

## 3. If it's the database

Open the service's **Database** tab and find the statement (use **Filter statements or tables**). Check:

- **p95 duration** of the statement over time: did it get slower, or is it called more often?
- **Calls** per request: a statement called 50 times per request is an N+1 query, fixed in code, not in the database.
- **Share of database time**: the statement at the top by **Most total time** is usually the best place to spend effort.
- **Connection pool**: *In use* at the *Maximum* means requests wait for a connection before any query runs. That wait shows up as a gap before the database span in traces.

The fix is usually an index, a smaller result set, fewer round trips, or a shorter transaction.

## 4. If it's shared or not obvious

- **Runtime charts** on the service's **Performance** tab (JVM services): CPU near the limit or heap near its maximum points at the process itself. Frequent full garbage collections make every request slower.
- **Dependency map**: select the service and look at its outgoing calls. A dependency with a rising p95 is a strong lead.
- **Anomalies**: anything else that changed on this service or its dependencies at the same time.

## 5. Confirm the fix

After the change, keep the endpoint focused on the **Latency** chart. Compare p95 at the same throughput as before; a fix measured in a quiet hour can disappoint at peak.

If you want to know the next time it happens, add an alert rule: *p95 latency above* a value a little over today's normal, for that service. See [Alerts](../product/alerts.md).

## Related

- [Traces](../product/traces.md)
- [Database monitoring](../product/database-monitoring.md)
- [API monitoring](../product/api-monitoring.md)
