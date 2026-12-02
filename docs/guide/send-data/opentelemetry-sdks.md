# OpenTelemetry SDKs

PulseOps speaks standard **OTLP over HTTP with protobuf**, so any OpenTelemetry SDK can send to it. You don't need a PulseOps library. This page gives the settings for the most common languages; the Java agent has [its own page](java.md).

## The settings every SDK needs

All official SDKs read the same environment variables, so in most cases connecting is only configuration:

```bash
OTEL_SERVICE_NAME=checkout-api
OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf
OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:8088/otlp
OTEL_EXPORTER_OTLP_HEADERS=x-pulseops-key=po_your_key_here
OTEL_EXPORTER_OTLP_COMPRESSION=gzip
OTEL_RESOURCE_ATTRIBUTES=deployment.environment=production,service.version=2.3.0
```

| Variable | Why it matters |
|---|---|
| `OTEL_SERVICE_NAME` | Must match the **Service name** in PulseOps (case doesn't matter). With a service-scoped key it is ignored and the key's service is used. |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | Must be `http/protobuf`. gRPC (port 4317) and `http/json` are refused with `415`. |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | Your PulseOps address plus `/otlp`. The SDK adds `/v1/traces`, `/v1/logs` and `/v1/metrics` itself. |
| `OTEL_EXPORTER_OTLP_HEADERS` | Carries the integration key. `Authorization=Bearer po_…` works too. |
| `OTEL_EXPORTER_OTLP_COMPRESSION` | Optional; gzip makes exports several times smaller. |
| `service.version` | Optional; turns every release into a [deployment marker](../product/deployments.md). |

> [!NOTE]
> If you set a per-signal endpoint such as `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, give the **full** URL, `http://localhost:8088/otlp/v1/traces`. Only the shared `OTEL_EXPORTER_OTLP_ENDPOINT` gets the path added for you.

## Node.js

Install the SDK with automatic instrumentation for Express, Fastify, NestJS, `http`, `pg`, `mysql2`, MongoDB, Redis and more:

```bash
npm install @opentelemetry/api @opentelemetry/auto-instrumentations-node
```

Set the environment variables above, then preload the instrumentation when you start the app:

```bash
export OTEL_TRACES_EXPORTER=otlp OTEL_METRICS_EXPORTER=otlp OTEL_LOGS_EXPORTER=otlp
node --require @opentelemetry/auto-instrumentations-node/register server.js
```

No code changes are needed. In `package.json` you can make it the start script:

```json
"scripts": { "start": "node --require @opentelemetry/auto-instrumentations-node/register server.js" }
```

## Python

Install the distribution and the HTTP exporter, then let the bootstrap tool add instrumentation for the libraries it finds (Flask, Django, FastAPI, requests, psycopg, SQLAlchemy and others):

```bash
pip install opentelemetry-distro opentelemetry-exporter-otlp-proto-http
opentelemetry-bootstrap -a install
```

Run your app through the launcher:

```bash
export OTEL_PYTHON_LOGGING_AUTO_INSTRUMENTATION_ENABLED=true   # also send log records
opentelemetry-instrument uvicorn app:app --host 0.0.0.0 --port 8000
```

> [!TIP]
> On Windows PowerShell set variables with `$env:OTEL_SERVICE_NAME = "checkout-api"` and so on, then run `opentelemetry-instrument python app.py`.

## Go

Go has no automatic agent; you set up the exporter once in `main` and wrap your HTTP handlers.

```go
import (
    "context"
    "net/http"

    "go.opentelemetry.io/contrib/instrumentation/net/http/otelhttp"
    "go.opentelemetry.io/otel"
    "go.opentelemetry.io/otel/exporters/otlp/otlptrace/otlptracehttp"
    sdktrace "go.opentelemetry.io/otel/sdk/trace"
)

func main() {
    ctx := context.Background()
    // Reads OTEL_EXPORTER_OTLP_ENDPOINT, _HEADERS and _COMPRESSION from the environment.
    exporter, err := otlptracehttp.New(ctx)
    if err != nil {
        panic(err)
    }
    tp := sdktrace.NewTracerProvider(sdktrace.WithBatcher(exporter))
    defer tp.Shutdown(ctx)
    otel.SetTracerProvider(tp)

    mux := http.NewServeMux()
    mux.HandleFunc("/orders/{id}", getOrder)
    http.ListenAndServe(":8080", otelhttp.NewHandler(mux, "server"))
}
```

`otelhttp` creates server spans with the method, status and route, which is all [API monitoring](../product/api-monitoring.md) needs. Add `otlpmetrichttp` and `otlploghttp` the same way if you want metrics and logs.

## .NET

```bash
dotnet add package OpenTelemetry.Extensions.Hosting
dotnet add package OpenTelemetry.Instrumentation.AspNetCore
dotnet add package OpenTelemetry.Instrumentation.Http
dotnet add package OpenTelemetry.Exporter.OpenTelemetryProtocol
```

```csharp
builder.Services.AddOpenTelemetry()
    .WithTracing(t => t
        .AddAspNetCoreInstrumentation()
        .AddHttpClientInstrumentation()
        .AddOtlpExporter())
    .WithMetrics(m => m
        .AddAspNetCoreInstrumentation()
        .AddOtlpExporter());
builder.Logging.AddOpenTelemetry(l => l.AddOtlpExporter());
```

`AddOtlpExporter()` reads the same `OTEL_EXPORTER_OTLP_*` variables, including the `http/protobuf` protocol.

## Other languages

Ruby, PHP, Rust, Erlang/Elixir, Swift and C++ all have OpenTelemetry SDKs with an OTLP/HTTP protobuf exporter. Use the settings at the top of this page. If a language only offers gRPC, run an [OpenTelemetry Collector](collector.md) next to it and let the Collector forward over HTTP.

## Make the most of your data

PulseOps follows the OpenTelemetry semantic conventions, current and older names alike. You get more out of it when your spans carry:

- `http.route` on server spans, so requests group by template rather than raw path.
- `db.system` and `db.query.text` (or the older `db.statement`) on database spans.
- `peer.service` on client spans that call something PulseOps doesn't monitor, so the [Dependency map](../product/dependency-map.md) names it nicely.
- `service.version` on the resource.

The complete list is in [OpenTelemetry mapping](opentelemetry-mapping.md).

## Check the connection

Open the service's **Connection** tab and send the app a request. Step 4 turns to **Data is arriving** within seconds of the first export. If it doesn't, the SDK's own log usually says why; the status codes are explained in [Error codes](../reference/error-codes.md).
