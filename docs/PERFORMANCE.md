# Performance

The load test plan and instructions are in [`performance/jmeter`](../performance/jmeter/README.md).

## Results

No load-test results have been recorded yet. Numbers are added here only from real runs, with the machine, settings and commit they were measured on; none are estimated.

## Design measures already in place

- Ingestion is asynchronous behind a bounded queue (503 `INGEST_BUSY` instead of unbounded memory), with per-key rate limits and request size limits.
- API metrics are pre-aggregated per minute with mergeable latency histograms; dashboards read aggregates, not raw requests.
- Lists use keyset pagination; time ranges are capped at 31 days and at most 1,440 points per series.
- Raw telemetry, metrics and ended intelligence are deleted in small batches by the retention job (Phase 17).
- Background jobs (detection, alerts, retention) process one organization at a time and bound their work per run.
