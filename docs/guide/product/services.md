# Services

A service is one running program that sends its own telemetry. The **Services** screen lists them all with their health; opening one shows its performance, its database calls, its deployments and its connection.

## The services list

**Observe → Services** shows every active service in the organization for the chosen time range: its health (with the reason), throughput, server error rate, p95 latency and when it last sent data. Select a service to open it.

A service appears here once it has been created. It has numbers once it has sent data. To add services, go to [Applications](../admin/applications.md).

## A service's page

The header shows the service's name and its application (select the application name to open it). An **Archived** label appears when the service is archived. Three tabs follow.

### Performance

How the service answers requests, for the chosen time range.

**Tiles.** *Health* (with reasons), *Throughput* (requests per second and the total), *Server errors* (share of 5xx; client errors are listed separately) and *p95 latency*.

**Charts.**

| Chart | Lines |
|---|---|
| **Latency** | p50, p95 and p99 response time |
| **Throughput** | Requests per second |
| **Server error rate** | Share of requests answered 5xx |

Dashed vertical lines mark [deployments](deployments.md), labelled with the version.

**Endpoints.** Every endpoint (method and route template, such as `GET /orders/{id}`) with requests, server errors, error rate, p50/p95/p99 latency and when it was last called. Filter by route with **Filter routes** and sort by *Most requests*, *Slowest (p95)*, *Most errors*, *Highest error rate* or *Route A–Z*.

Select an endpoint to **focus the charts on it**: the charts then show that endpoint only, and a label above them names it (*Charts: GET /orders/{id}*). Select the **×** on that label to return to the whole service.

**Runtime** (JVM services). When the service exports OpenTelemetry Java agent metrics, three more charts appear: **CPU** (share of the CPU the process used), **Heap memory** (used and limit) and **Threads**. Services that do not send these metrics do not show the section.

**Deployments.** The versions of this service over the last 30 days: version, how it was recorded (detected, announced by a pipeline, or recorded by hand), environment, what changed and when. Owners and admins can **Record a deployment** by hand or delete one. See [Deployments](deployments.md).

### Database

How much time the service spends in its databases and which statements cost it. Covered in full on [Database monitoring](database-monitoring.md).

### Connection

How the service sends data, and whether it is arriving right now. The four-step guide described in [Connect your first service](../get-started/first-service.md):

1. **Choose how the service sends data**: Java agent, OpenTelemetry (OTLP) or REST API.
2. **Get an integration key**: shows how many active keys can send for this service, and creates one in a click.
3. **Set up the application**: the exact commands and settings, filled in with this service's name and your PulseOps address.
4. **Check that data arrives**: *Data is arriving. Latest 12 seconds ago*, or *Waiting for the first data from this service*.

The tab refreshes itself every few seconds while it waits for data, and every 30 seconds once data is flowing.

**Service actions** on this tab (owners and admins):

| Action | Effect |
|---|---|
| **Turn ingestion off** | The service rejects all new data (`403 INGESTION_DISABLED`) until you turn it on again. Use it to stop a misbehaving sender without revoking its key. |
| **Turn ingestion on** | Accepts data again. |
| **Archive** | Hides the service from monitoring and rejects its data. Its history stays. |
| **Restore service** | Makes an archived service active again. Turn ingestion on afterwards if it was off. |

Deleting a service for good is not on a screen yet: archive it, or delete it through the API (`DELETE /api/v1/organizations/{orgId}/services/{serviceId}`), which also revokes the keys that worked only for that service. See [Applications](../admin/applications.md).

## Reading a service quickly

A practical order when something looks wrong:

1. **Performance tiles**: is it errors, latency, or traffic?
2. **Latency chart**: did p95 rise while p50 stayed flat? Then a subset of requests got slow (one endpoint, one dependency). Did everything rise? Then something shared (database, CPU, a dependency).
3. **Dashed lines**: did it start right after a deployment?
4. **Endpoints sorted by Slowest (p95) or Most errors**: which endpoint? Select it to focus the charts.
5. **Database tab**: is the time spent in the database?
6. Jump to [Traces](traces.md) filtered to the service and to failed or slow requests.

The [Investigate a slow endpoint](../workflows/investigate-a-slow-endpoint.md) workflow follows this path with an example.

## Related

- [API monitoring](api-monitoring.md): the same performance view with a service picker
- [Anomalies](anomalies.md): when PulseOps thinks the service is behaving unusually
- [API reference: service monitoring](../reference/api-telemetry.md#service-monitoring)
