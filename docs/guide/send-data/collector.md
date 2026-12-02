# OpenTelemetry Collector

The OpenTelemetry Collector is a separate program that receives telemetry from your services, processes it, and forwards it. Put one between your services and PulseOps when:

- your services already send to a Collector, or use gRPC, which PulseOps doesn't accept directly;
- you want one place to hold the integration key, instead of giving it to every service;
- you want to filter, sample or enrich data before it leaves your network;
- many services on one host should share a single connection.

## Configuration

The Collector receives OTLP on its usual ports (gRPC 4317 and HTTP 4318) and forwards with the `otlphttp` exporter, which uses protobuf by default:

```yaml
receivers:
  otlp:
    protocols:
      grpc:
        endpoint: 0.0.0.0:4317
      http:
        endpoint: 0.0.0.0:4318

processors:
  memory_limiter:
    check_interval: 1s
    limit_mib: 200
  batch:
    send_batch_size: 1000
    timeout: 5s

exporters:
  otlphttp/pulseops:
    endpoint: http://pulseops.internal:8088/otlp
    compression: gzip
    headers:
      x-pulseops-key: ${env:PULSEOPS_INGEST_KEY}
    retry_on_failure:
      enabled: true
    sending_queue:
      enabled: true

service:
  pipelines:
    traces:
      receivers: [otlp]
      processors: [memory_limiter, batch]
      exporters: [otlphttp/pulseops]
    metrics:
      receivers: [otlp]
      processors: [memory_limiter, batch]
      exporters: [otlphttp/pulseops]
    logs:
      receivers: [otlp]
      processors: [memory_limiter, batch]
      exporters: [otlphttp/pulseops]
```

Start it with the key in the environment:

```bash
docker run -d --name otelcol \
  -e PULSEOPS_INGEST_KEY=po_your_key_here \
  -v "$PWD/collector.yaml:/etc/otelcol-contrib/config.yaml:ro" \
  -p 4317:4317 -p 4318:4318 \
  otel/opentelemetry-collector-contrib:latest
```

Your services then point at the Collector (`OTEL_EXPORTER_OTLP_ENDPOINT=http://otelcol:4318`, any protocol) and need no key at all.

## Which key to use

A Collector usually carries data for **several services**, so give it a **project-wide** key, created on the application's page under **Integration keys**. Each service's `service.name` then decides where its data goes, and must match a service that exists in that application.

> [!IMPORTANT]
> With a service-scoped key, everything the Collector forwards is stored under that one service, whatever the services call themselves. Use service-scoped keys only for a Collector that serves one service.

If the Collector carries services from **different applications**, add one `otlphttp` exporter per application, each with its own key, and route with the `routing` connector or separate pipelines.

## Batch size

PulseOps accepts at most 1 MiB per request (after gzip) and 2,000 metric series per request. The `batch` processor above, with gzip, stays well inside that for normal traffic. If the Collector logs `413 Payload Too Large`, lower `send_batch_size` or add `send_batch_max_size: 1000`.

When PulseOps is busy it answers `429` or `503` with `Retry-After`; `retry_on_failure` and `sending_queue` make the Collector wait and resend rather than drop the data.

## Useful processors

| Goal | Processor |
|---|---|
| Drop health-check noise | `filter` with a condition on `attributes["http.route"] == "/health"` |
| Keep only a share of traces | `probabilistic_sampler` with `sampling_percentage: 25` |
| Add the environment to everything | `resource` with `deployment.environment` upserted |
| Remove an attribute you never want stored | `attributes` with `action: delete` |

PulseOps already removes secrets on arrival ([Data privacy](privacy.md)); processors in the Collector stop data before it leaves your network at all.
