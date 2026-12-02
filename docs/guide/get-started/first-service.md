# Connect your first service

Create an application and a service, get an integration key, send data, and watch the service turn **Connected**. It takes about ten minutes.

You need a running PulseOps ([Quickstart](quickstart.md)) and an account that is **owner** or **admin** of the organization (whoever created the organization is its owner).

## 1. Create an application

An **application** (called a *project* in the API and on the projects screen) groups the services that make up one product, for example *Checkout* or *Mobile API*.

1. In the sidebar, select **Applications**.
2. Select **New project**.
3. Enter a **Project name** such as `Checkout`, choose the **Environment** (Production, Staging, Testing, Development or Other) and, if you like, the technology and a description.
4. Select **Create project**.

## 2. Add a service

A **service** is one running program that sends its own telemetry, such as `order-service`.

1. Open the application you just created.
2. Under **Services**, select **Add a service**.
3. Enter the **Service name** exactly as your application will report it. For OpenTelemetry this is the `service.name` you will configure (for example `order-service`).
4. Choose its **Technology** and select **Add service**.

The service starts as **Not connected**.

## 3. Follow the connection guide

Open the service and select the **Connection** tab. It has four numbered steps and updates by itself when data arrives.

### Step 1: Choose how the service sends data

| Method | Choose it when |
|---|---|
| **Java agent** | The service runs on the JVM (Spring Boot, Quarkus, plain Java). No code changes: the OpenTelemetry Java agent captures HTTP requests, database calls, logs and JVM metrics. |
| **OpenTelemetry (OTLP)** | The service already uses, or can use, an OpenTelemetry SDK or Collector, in any language. |
| **REST API** | You want to send events and metrics yourself as JSON, from a script or a language without OpenTelemetry. |

The status changes to **Waiting for data**.

### Step 2: Get an integration key

Select **Create a key for this service**. PulseOps creates a key named after the service that can send data for this service only, and never expires until you revoke it.

To choose the name, the expiry (30 days, 90 days, a year or never) or a key that works for **any service in the application**, create it on the application's page instead, under **Integration keys** → **Create key**. See [Integration keys](../admin/integration-keys.md).

> [!IMPORTANT]
> The key (it starts with `po_`) is shown **once**. Copy it into your secret store or environment now. PulseOps keeps only a hash of it and can never show it again. If you lose it, create a new one and revoke the old one.

### Step 3: Set up the application

The guide shows the exact settings for the method you chose, already filled in with this service's name and your PulseOps address. For the Java agent, for example:

```bash
java -javaagent:/path/to/opentelemetry-javaagent.jar \
  -Dotel.service.name=order-service \
  -Dotel.exporter.otlp.protocol=http/protobuf \
  -Dotel.exporter.otlp.compression=gzip \
  -Dotel.exporter.otlp.endpoint=http://localhost:8088/otlp \
  -Dotel.exporter.otlp.headers=x-pulseops-key=${PULSEOPS_INGEST_KEY} \
  -jar order-service.jar
```

More detail per method: [Java and Spring Boot](../send-data/java.md), [OpenTelemetry SDKs](../send-data/opentelemetry-sdks.md), [REST API](../send-data/rest-api.md).

### Step 4: Check that data arrives

Start your application and send it a request. Within a few seconds the step shows **Data is arriving** and the service turns **Connected**.

> [!NOTE]
> A service is marked connected **only when real data has been received and processed**, not when a key is created or a method is chosen. If nothing arrives for 15 minutes the guide says so, so you always know whether data is flowing right now.

## Try it without an application

If you just want to see the flow work, choose **REST API** in step 1, create a key in step 2, and send one request from a terminal. Replace the key and service name with yours:

**PowerShell**

```powershell
$key = "po_your_key_here"
$body = @{
  service = "order-service"
  events  = @(@{
    type = "performance"; name = "GET /orders/{id}"; httpMethod = "GET"; path = "/orders/42"
    statusCode = 200; durationMs = 37; timestamp = (Get-Date).ToUniversalTime().ToString("o")
  })
} | ConvertTo-Json -Depth 4
Invoke-RestMethod -Method Post -Uri http://localhost:8088/api/v1/ingest/v1/events `
  -Headers @{ "X-PulseOps-Key" = $key } -ContentType "application/json" -Body $body
```

**bash**

```bash
curl -s -X POST http://localhost:8088/api/v1/ingest/v1/events \
  -H "X-PulseOps-Key: po_your_key_here" -H "Content-Type: application/json" \
  -d '{"service":"order-service","events":[{"type":"performance","name":"GET /orders/{id}",
       "httpMethod":"GET","path":"/orders/42","statusCode":200,"durationMs":37,
       "timestamp":"'"$(date -u +%Y-%m-%dT%H:%M:%SZ)"'"}]}'
```

The answer is `{"batchId": "…", "accepted": 1}` and the service turns **Connected**. Open the **Performance** tab to see the request.

## If it does not connect

| What you see | What it means | Fix |
|---|---|---|
| `401 INVALID_CREDENTIAL` | The key is wrong, or was copied with extra characters (such as `< >`) | Paste the key exactly; create a new one if unsure |
| `401 CREDENTIAL_REVOKED` / `CREDENTIAL_EXPIRED` | The key was revoked or has expired | Create a new key |
| `404 UNKNOWN_SERVICE` | The service name in the data does not match any service of the application | Use the service name exactly as created (case does not matter) |
| `403 INGESTION_DISABLED` | Ingestion is turned off for this service | Turn it on again on the **Connection** tab |
| `415` from an OpenTelemetry exporter | The exporter uses gRPC or JSON | Set `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf` |
| Nothing at all | The application cannot reach PulseOps | Check the endpoint address; from a container, `localhost` means the container itself |

More causes and fixes: [Troubleshooting](../self-hosting/troubleshooting.md).

## Next steps

:::cards
- [Core concepts](concepts.md) — How applications, services, keys and signals fit together.
- [Services](../product/services.md) — Everything the service screen shows.
- [Track deployments](../send-data/deployments-from-ci.md) — Tell PulseOps when a new version goes live.
:::
