# Applications and services

How to organize what you monitor: create applications, add services, and archive, restore or delete them.

**Set up → Applications** opens *Projects and services*. (An application and a project are the same thing: the sidebar says *Applications*, the screen and the API say *projects*.)

## How to structure your organization

- **One application per product or system** that is deployed and owned together: *Shop*, *Mobile API*, *Data pipeline*.
- **One service per running program**: each process or container image that sends its own telemetry, such as `web-gateway`, `order-service`, `payment-service`.
- **Production and staging**: either separate applications (*Shop* and *Shop staging*) or the same services distinguished by `deployment.environment.name`. Separate applications keep their incidents, keys and alert scopes apart, which most teams prefer.

Why it matters:

| Uses the application | Effect |
|---|---|
| Automatic incidents | Anomalies of one application are grouped into one incident |
| Integration keys | A key belongs to one application |
| Overview, Analytics, Incidents, Alerts | Can be filtered or scoped to one application |

## Applications

### Create

**New project** asks for:

| Field | |
|---|---|
| **Project name** | 2–120 characters, unique among the organization's projects |
| **Environment** | Production, Staging, Testing, Development or Other |
| **Technology (optional)** | Free text, such as *Java 21, Spring Boot, PostgreSQL* |
| **Description (optional)** | |

Region and application type can be set through the API.

### The applications list

Each application with its environment and **Services connected** (for example *3 of 4*). Use **Search projects** and the status filter (*Active* or *Archived*). Select one to open it.

### An application's page

- **Services**: each service with its technology, connection status and when it last sent data. **Add a service** creates one.
- **Integration keys**: the application's keys, see [Integration keys](integration-keys.md).
- Actions: **Archive**, **Restore**, **Delete**.

### Archive, restore, delete

| Action | Effect | Undo |
|---|---|---|
| **Archive project** | Its services stop accepting telemetry; no new services or keys can be added. Existing data stays and remains visible in history | **Restore project**. Services you archived separately stay archived |
| **Delete project** | You type the project's name to confirm. Its services are deleted and **every key of the project is revoked**, so connected applications stop sending at once | Cannot be undone |

## Services

### Add a service

**Add a service** on the application's page:

| Field | |
|---|---|
| **Service name** | Unique within the application. **Use exactly the name your application reports**: OpenTelemetry's `service.name` is matched to it, case-insensitively |
| **Technology** | Java / Spring Boot, Python, Node.js, .NET, Go, Custom (REST), OpenTelemetry or Other. It chooses the suggested connection method |
| **Description** | Optional |

Then connect it: [Connect your first service](../get-started/first-service.md).

> [!NOTE]
> Services are never created automatically from incoming data. Data naming a service that does not exist is rejected with `UNKNOWN_SERVICE`, so a typo or a stray test cannot create clutter.

### Archive, restore, turn ingestion off

On the service's **Connection** tab: **Turn ingestion off / on**, **Archive** and **Restore service**. See [Services](../product/services.md#connection).

### Delete a service

Not available on a screen yet. Archive the service, or delete it with the API (`DELETE /api/v1/organizations/{orgId}/services/{serviceId}`, owner or admin), which also revokes the keys that worked only for that service.

## Who can do this

Owners and admins can create, archive, restore and delete applications and services. Members and viewers can see them.

## Related

- [Integration keys](integration-keys.md)
- [Onboard an application](../workflows/onboard-an-application.md)
- [API reference: projects and services](../reference/api-projects.md)
