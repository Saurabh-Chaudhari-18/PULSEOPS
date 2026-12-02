# Onboard an application

A checklist for bringing a whole product into PulseOps, from nothing to watched and alerted. Plan on an hour for a handful of services. You need the **owner** or **admin** role.

## Before you start

Make a short list of the product's running programs: everything that receives requests or does work on its own. For a typical web shop:

| Service | Technology | How it will send data |
|---|---|---|
| `web-gateway` | Node.js | OpenTelemetry SDK |
| `order-service` | Spring Boot | Java agent |
| `payment-service` | Spring Boot | Java agent |
| `nightly-export` | Python script | REST API |

Use the names the programs will report as `service.name`. Short, lower-case, with hyphens, and the same in every environment.

## 1. Create the application

**Set up → Applications → New project**. Give it the product's name, choose its **Environment**, and select **Create project**.

> [!TIP]
> Keep production and staging in **separate** applications (*Shop* and *Shop staging*). Then incidents, alert rules and keys never mix, and a load test in staging can't page anyone.

## 2. Add every service

On the application's page, select **Add a service** once per row of your list. Choose the right **Technology**: it picks the suggested connection method on the **Connection** tab.

## 3. Decide on keys

| Situation | Key |
|---|---|
| Each service is deployed on its own | A **service-scoped** key per service, from its **Connection** tab |
| An OpenTelemetry Collector forwards for several services | One **project-wide** key for the Collector |
| A CI pipeline announces deployments for several services | One project-wide key for the pipeline, with an expiry |

Put each key into your secret store as soon as it is shown; it is shown only once. See [Integration keys](../admin/integration-keys.md).

## 4. Connect the services

Follow each service's **Connection** tab, or the guide for its language:

- [Java and Spring Boot](../send-data/java.md)
- [OpenTelemetry SDKs](../send-data/opentelemetry-sdks.md)
- [OpenTelemetry Collector](../send-data/collector.md)
- [REST API](../send-data/rest-api.md)

Set `service.version` and `deployment.environment.name` on every service while you are there; it costs one line and gives you deployment markers.

## 5. Check the data is complete

Send some real traffic, then go through this list:

- [ ] **Set up → Applications** shows *4 of 4* services connected.
- [ ] Each service's **Performance** tab lists endpoints with route templates (`/orders/{id}`), not raw paths with IDs.
- [ ] Services that use a database have statements on their **Database** tab.
- [ ] **Observe → Dependency map** shows the calls between your services, and the databases and external APIs you expect.
- [ ] **Observe → Traces**: a request that crosses services shows every service in one trace. If a trace stops at a service boundary, the caller or callee isn't propagating `traceparent`.
- [ ] **Observe → Logs**: log lines arrive and the ones written during a request have a trace link.

## 6. Announce deployments

Add the deployment call to each service's pipeline: [Deployments from CI/CD](../send-data/deployments-from-ci.md).

## 7. Set up alerting

At minimum, an *Incident opened* rule to your on-call channel and a *Server error rate* rule for the services customers touch. [Set up on-call alerts](set-up-on-call-alerts.md) walks through it.

## 8. Give the team access

Add the engineers who will respond as **Member**, the people who only look as **Viewer**. See [Team and roles](../admin/team-and-roles.md).

## 9. Let the baseline build

Anomaly detection needs **30 minutes** of history per measurement before it judges anything, and it gets better over the first few hours as it learns each service's normal range. The **Anomalies** screen tells you how many series are *not judged yet*. Nothing to do but wait.

## Done when

- Every service is **Connected** and shows the right endpoints.
- A deployment appears as a marker on the charts.
- A **Send test** on your alert channel reaches the on-call person.
- The team can sign in and see the application.
