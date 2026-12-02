# Explore with demo data

One command fills a local PulseOps with three realistic applications and two and a half hours of history, then stages three problems live, which PulseOps reports as two incidents, so you can try every screen without instrumenting anything.

> [!WARNING]
> The demo script signs in as `demo@example.com` with a password that is published in these docs. It refuses to run against anything but the computer it runs on. Never load demo data into an installation other people use.

## What you get

| Application | Services | What they do |
|---|---|---|
| **Shop** (production) | `web-gateway`, `order-service`, `payment-service`, `inventory-service` | A storefront: checkout calls orders, orders call payments (which call Stripe), product pages check stock (which sometimes asks a supplier API) |
| **Mobile API** (production) | `mobile-bff`, `user-service` | The mobile apps' backend; the home screen also calls `order-service` in Shop |
| **Analytics** (staging) | `report-worker` | Consumes order events from a Kafka topic and runs a reporting job every five minutes |

It also creates an email channel called **Demo on-call (email)**, three alert rules (*Payment errors above 5%*, *Checkout slower than 1 s (p95)* and *Any incident opened*), three service level objectives (*Checkout availability*, *Payments availability* with burn-rate alerts, and *Order pages within 1 s*), and one integration key per application, valid for 7 days.

All data goes in through the same OpenTelemetry endpoint real applications use: traces across services, database calls, Kafka publish and consume, outside calls to Stripe and a supplier API, logs, JVM metrics and connection-pool metrics.

## Run it

You need PulseOps running with **email verification off** (the [Quickstart](quickstart.md) does that), the ML service running (it is part of the Docker setup), and Python 3.8 or newer. The script uses only Python's standard library.

```powershell
cd PULSEOPS
python scripts\demo_data.py --url http://localhost:8088
```

Use the address your browser uses for PulseOps: `http://localhost:8088` for Docker; for a development setup, the backend's address (for example `http://localhost:18080`). On Windows, if `python` is not found, use `py`.

Loading the history takes a minute or two. Then the live run starts; leave the window open. <kbd>Ctrl</kbd> <kbd>C</kbd> stops it at any time, and everything sent so far stays.

| Option | Default | Meaning |
|---|---|---|
| `--url` | `PULSEOPS_BACKEND_URL` or `http://localhost:8080` | Where PulseOps is |
| `--history-minutes` | 150 | Normal history to load first (30–1440) |
| `--live-minutes` | 30 | Live minutes with incidents; `0` loads history only |
| `--past-incidents` | off | Load the incident timeline as the last 30 minutes of history, at once, instead of live (see below) |

Run it again later and it continues where it stopped: it fills only the gap since the last data (no minute is counted twice), and the payment-service release numbers carry on.

## The incidents as past data, at once

Don't want to wait half an hour? Load the same three problems as data that already happened, then find them with [Replay](../product/replay.md):

```powershell
python scripts\demo_data.py --url http://localhost:8088 --past-incidents
```

It loads the normal history and then the 30-minute incident timeline, ending now, in under a minute, and prints the period to replay. Live detection only looks at the last few minutes, where everything is healthy again, so it reports nothing: that is the point. Open **Insights → Replay**, choose **Last hour**, and start the replay. After a few seconds it shows what detection would have found:

- **Error rate increase on 4 services with slow database**: the 2.5.0 deployment, its slow query and the full connection pool, with the supplier outage that followed joining the same incident (it is the same application, Shop, and the first incident had not recovered yet). Likely causes: *Slow database queries*, *Database connection pool exhaustion*, *Deployment of version 2.5.0*.
- **Traffic drop on mobile-bff and user-service**: the broken mobile release.

Because the demo's data stops when the script ends, replaying a period that runs past that moment also shows traffic drops at the end: the data simply stopped arriving.

Run it on a fresh demo organization, or at least 30 minutes after the last demo data: it refuses to write over minutes that already have demo data.

## The live timeline

| Minute | What happens | What to look for |
|---|---|---|
| 0–3 | Everything is healthy | Overview all green; charts flat |
| 3 | `payment-service` **2.5.0** is deployed. Its new payment lookup query takes about a second, the connection pool fills up, and about one payment in five times out | A dashed deployment line on payment-service's charts |
| ~6 | Detection notices | Anomalies on payment-service (database p95 from about 22 ms to 3 s, pool at 96%, errors, latency) and upstream on order-service and web-gateway; an incident opens; the sidebar shows a red count |
| 8 | The supplier API starts failing | — |
| ~11 | | inventory-service anomalies: about half of its requests fail and p95 is many times higher. They join the open incident, because it is the same application (Shop) |
| 14 | `mobile-bff` traffic falls by 90% (a broken app release) | — |
| 15 | `payment-service` **2.5.1** fixes the query | A second deployment line; payment anomalies start to recover |
| ~17 | | Request-rate drops on mobile-bff and user-service open a second incident (Mobile API) |
| 22 | Everything is healthy again | Anomalies recover; incidents nobody touched resolve themselves |

## A guided tour

Follow along while the live run plays:

1. **Overview** (minute 0). All seven services, their traffic and health. Open the [Dependency map](../product/dependency-map.md): gateway → orders → payments → Stripe, the database nodes, the `order-events` queue and the cross-application call from mobile-bff to order-service.
2. **Traces.** Open a `POST /api/checkout` trace and follow it through four services into the database, Stripe and the queue. See [Traces](../product/traces.md).
3. **payment-service → Database** (minute 4–5). The `SELECT … FROM payments …` statement climbs to the top of the statement list, and the connection pool chart fills.
4. **Anomalies** (minute 6–7). Each anomaly says what changed in a sentence.
5. **Incidents** (minute 7). Open the incident. Look at **Linked anomalies**, the **Evidence** tabs (slowest traces, failing traces, warnings and errors, slowest statements) and the **Root cause analysis** panel: expect *Deployment of version 2.5.0*, *Slow database queries* and *Database connection pool exhaustion* near the top.
6. **Work the incident.** Acknowledge it, assign it to yourself, add a comment. Each step appears in the timeline.
7. **Alerts.** The *Payment errors above 5%* and *Any incident opened* rules fire. With the demo's email channel the messages appear in the backend's log (development setups print emails instead of sending them).
8. **The incident grows, and a second one opens** (minutes 11 and 17). The supplier outage's anomalies on inventory-service join the first incident, whose title becomes *Error rate increase on 4 services with slow database* and whose analysis adds *Failing downstream dependency* (`supplier-api`). The mobile drop opens *Traffic drop on mobile-bff and user-service*; its analysis is weak, because the analysed period also covers the minutes before the drop (see [Known limitations](../reference/known-limitations.md#detection-incidents-and-analysis)).
9. **Recovery** (minute 22+). Anomalies move to *Recovered*; incidents nobody worked on resolve themselves with an *anomalies recovered* event. Resolve the one you acknowledged yourself, with resolution notes.
10. **Errors** (from minute 6). The new `QueryTimeoutException` and `PaymentUnavailableException` issues appear marked **New**, with their stack traces and the version they came with; later the supplier's `HTTPError`. Resolve one and watch it come back as **Regressed** if it happens again. See [Errors](../product/errors.md).
11. **Service levels** (from minute 6). *Payments availability* burns its budget fast: its fast-burn alert fires, and because the demo has only a few hours of history, the status soon turns *Budget spent*. *Checkout availability* shows the same incident from the customer's side. See [Service levels](../product/service-levels.md).
12. **Analytics** afterwards: incidents opened, time to acknowledge and resolve, most common causes, reliability per service.

> [!NOTE]
> Anomalies appear about three minutes after each problem starts, because detection needs most of the last five minutes to agree before it reports anything. This is deliberate: one bad minute is not an anomaly.

## Cleaning up

The demo data lives in its own organization, **PulseOps Demo**, so it never mixes with your own. Raw data expires with the normal [retention](../admin/data-retention.md) periods. To remove the organization at once, delete it through the API (`DELETE /api/v1/organizations/{orgId}` with its slug, see [Organization settings](../admin/organization.md)); on a throwaway Docker install you can also reset everything with `docker compose down -v`.
