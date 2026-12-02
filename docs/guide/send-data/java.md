# Java and Spring Boot

The OpenTelemetry Java agent is the recommended way to connect a JVM service. You add one `-javaagent` flag at startup and change no code. The agent captures incoming and outgoing HTTP calls, JDBC queries, logs, exceptions and JVM metrics, and sends them to PulseOps.

It works with Spring Boot, Quarkus, Micronaut, Jakarta EE servers and plain Java, on Java 8 or later.

## Before you start

- A service in PulseOps whose **Service name** matches what you will set as `otel.service.name`. See [Connect your first service](../get-started/first-service.md).
- An integration key (`po_…`). The service's **Connection** tab can create one.
- The agent JAR. Download `opentelemetry-javaagent.jar` from the OpenTelemetry Java instrumentation releases on GitHub and keep it next to your application.

## Start the service with the agent

Keep the key out of your command line history and source code: put it in an environment variable.

**Linux and macOS**

```bash
export PULSEOPS_INGEST_KEY=po_your_key_here

java -javaagent:/opt/otel/opentelemetry-javaagent.jar \
  -Dotel.service.name=order-service \
  -Dotel.exporter.otlp.protocol=http/protobuf \
  -Dotel.exporter.otlp.compression=gzip \
  -Dotel.exporter.otlp.endpoint=http://localhost:8088/otlp \
  -Dotel.exporter.otlp.headers=x-pulseops-key=${PULSEOPS_INGEST_KEY} \
  -Dotel.resource.attributes=deployment.environment=production \
  -jar order-service.jar
```

**Windows PowerShell**

```powershell
$env:PULSEOPS_INGEST_KEY = "po_your_key_here"

java "-javaagent:C:\otel\opentelemetry-javaagent.jar" `
  "-Dotel.service.name=order-service" `
  "-Dotel.exporter.otlp.protocol=http/protobuf" `
  "-Dotel.exporter.otlp.compression=gzip" `
  "-Dotel.exporter.otlp.endpoint=http://localhost:8088/otlp" `
  "-Dotel.exporter.otlp.headers=x-pulseops-key=$env:PULSEOPS_INGEST_KEY" `
  "-Dotel.resource.attributes=deployment.environment=production" `
  -jar order-service.jar
```

> [!IMPORTANT]
> `otel.exporter.otlp.protocol` must be `http/protobuf`. PulseOps does not accept gRPC or OTLP/JSON, and answers `415` with a hint if it receives them.

## The same settings as environment variables

Every `-Dotel.…` property has an environment-variable form. This is usually easier in containers and in Kubernetes:

| Environment variable | Value |
|---|---|
| `JAVA_TOOL_OPTIONS` | `-javaagent:/opt/otel/opentelemetry-javaagent.jar` |
| `OTEL_SERVICE_NAME` | `order-service` |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `http/protobuf` |
| `OTEL_EXPORTER_OTLP_COMPRESSION` | `gzip` |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:8088/otlp` |
| `OTEL_EXPORTER_OTLP_HEADERS` | `x-pulseops-key=po_your_key_here` |
| `OTEL_RESOURCE_ATTRIBUTES` | `deployment.environment=production,service.version=1.4.3` |

A Dockerfile then needs only:

```dockerfile
FROM eclipse-temurin:21-jre
COPY opentelemetry-javaagent.jar /opt/otel/
COPY target/order-service.jar /app/app.jar
ENV JAVA_TOOL_OPTIONS="-javaagent:/opt/otel/opentelemetry-javaagent.jar" \
    OTEL_SERVICE_NAME=order-service \
    OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf \
    OTEL_EXPORTER_OTLP_COMPRESSION=gzip
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
```

Pass `OTEL_EXPORTER_OTLP_ENDPOINT` and `OTEL_EXPORTER_OTLP_HEADERS` when you run the container, from your secret store.

## Report the version

Add `service.version` to the resource attributes and every new version becomes a [deployment marker](../product/deployments.md) automatically, with no CI changes:

```text
-Dotel.resource.attributes=deployment.environment=production,service.version=1.4.3
```

Most build tools can fill this in. With Maven, for example, `service.version=${project.version}` in a start script, or read it from your image tag.

## Run from IntelliJ IDEA

1. **Run → Edit Configurations…** and select your application's configuration.
2. Under **Modify options**, turn on **Add VM options**.
3. Paste the `-javaagent` and `-Dotel.…` options (without `java` and `-jar`) into **VM options**.
4. IntelliJ doesn't expand variables inside VM options, so put the key in **Environment variables** instead, as `OTEL_EXPORTER_OTLP_HEADERS=x-pulseops-key=po_…`, and leave `-Dotel.exporter.otlp.headers` out of the VM options.
5. Run. The service turns **Connected** within a few seconds of its first request.

## What you get

| PulseOps screen | Comes from |
|---|---|
| API monitoring | Spring MVC, WebFlux, JAX-RS and servlet server spans, with `http.route` templates |
| Database monitoring | JDBC, R2DBC, Hibernate spans with the statement shape (the agent already removes values) |
| Connection pool chart | HikariCP and other pool metrics (`db.client.connection.*`) |
| Service runtime | `jvm.cpu.recent_utilization`, `jvm.memory.used` / `limit` (heap), `jvm.thread.count`, `jvm.class.count` |
| Logs | Logback and Log4j records, with trace IDs |
| Traces | Every span, including outgoing `RestTemplate`, `WebClient`, `HttpClient`, Kafka and JMS calls |
| Dependency map | Outgoing HTTP calls and messaging to other services and external systems |

PulseOps labels the connection as **Java agent** when it recognises the agent in the data.

## Tuning

| Want | Setting |
|---|---|
| Less trace volume on a busy service | `-Dotel.traces.sampler=parentbased_traceidratio -Dotel.traces.sampler.arg=0.25` keeps a quarter of traces. Request rates are then based on sampled requests too. |
| Export metrics more often | `-Dotel.metric.export.interval=30000` (milliseconds; default 60 s) |
| Turn off one instrumentation | `-Dotel.instrumentation.<name>.enabled=false`, for example `jdbc` |
| Send logs another way | `-Dotel.logs.exporter=none` |

> [!WARNING]
> Sampling makes request counts and error rates reflect the sample, and anomaly detection then works on fewer points. Keep 100% sampling unless volume is a real problem.

## The sample service

The repository has a complete example in `examples/order-service`: an ordinary Spring Boot service with no PulseOps code, a script that starts it with the agent, a traffic generator and fault injection (`slow-db`, errors, latency). It is the fastest way to see every screen fill with realistic data. See `examples/order-service/README.md`.

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| Agent logs `Failed to export spans … 401` | Wrong or revoked key, or the header name is misspelt. It must be `x-pulseops-key=po_…`. |
| `… 404` from the exporter | The endpoint lacks `/otlp`, or with a project-wide key the `service.name` doesn't match a service in the application. |
| `… 415` | The protocol is still `grpc`. Set `http/protobuf`. |
| Service stays **Waiting for data** | The application received no requests yet, or it can't reach PulseOps. Look for `OtlpHttp…Exporter` errors in its log. |
| No database operations | The JDBC driver isn't instrumented (very old driver), or it runs on a different service name. |

More in [Troubleshooting](../self-hosting/troubleshooting.md).
