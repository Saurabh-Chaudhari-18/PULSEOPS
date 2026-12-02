-- PulseOps V18: service level objectives and error budgets (ADR-035).
--
-- An SLO states what share of a service's requests (or of one endpoint's) must be good over a
-- rolling window: "99.9% of requests succeed over 30 days", or "95% finish within 500 ms".
-- Good and bad requests are counted from api_metrics, so no new telemetry is stored. A latency
-- threshold must be one of the latency histogram's bucket bounds (ADR-014): then "faster than
-- the threshold" is an exact count, not an estimate.
CREATE TABLE slos (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id      uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    project_id           uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    service_id           uuid NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    name                 text NOT NULL CHECK (length(trim(name)) BETWEEN 2 AND 160),
    description          text CHECK (length(description) <= 1000),
    objective            text NOT NULL CHECK (objective IN ('availability', 'latency')),
    target_percent       numeric(6, 3) NOT NULL CHECK (target_percent >= 50 AND target_percent < 100),
    latency_threshold_ms double precision,
    window_days          int NOT NULL CHECK (window_days IN (7, 14, 28, 30)),
    http_method          text CHECK (http_method IN ('GET','POST','PUT','PATCH','DELETE','HEAD','OPTIONS','OTHER')),
    route_template       text CHECK (length(route_template) BETWEEN 1 AND 300),
    created_by           uuid REFERENCES users(id) ON DELETE SET NULL,
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    CHECK ((objective = 'latency') = (latency_threshold_ms IS NOT NULL)),
    CHECK (latency_threshold_ms IS NULL OR latency_threshold_ms > 0),
    CHECK ((http_method IS NULL) = (route_template IS NULL))
);
CREATE UNIQUE INDEX slos_name_uq ON slos (organization_id, lower(name));
CREATE INDEX slos_service_idx ON slos (service_id);
CREATE TRIGGER slos_updated_at BEFORE UPDATE ON slos FOR EACH ROW EXECUTE FUNCTION pulseops_set_updated_at();

ALTER TABLE slos ENABLE ROW LEVEL SECURITY;
ALTER TABLE slos FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON slos
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

-- Burn-rate alerts: an alert rule on how fast an SLO spends its error budget. Deleting the SLO
-- deletes its rules (and, through them, their history).
ALTER TABLE alert_rules ADD COLUMN slo_id uuid REFERENCES slos(id) ON DELETE CASCADE;
CREATE INDEX alert_rules_slo_idx ON alert_rules (slo_id) WHERE slo_id IS NOT NULL;
ALTER TABLE alert_rules DROP CONSTRAINT alert_rules_metric_check;
ALTER TABLE alert_rules ADD CONSTRAINT alert_rules_metric_check
    CHECK (metric IN ('error_rate', 'p95_latency', 'p99_latency', 'avg_latency', 'request_rate', 'availability',
                      'db_duration', 'service_unavailable', 'incident_opened', 'slo_burn_rate'));
ALTER TABLE alert_rules ADD CONSTRAINT alert_rules_slo_check CHECK ((metric = 'slo_burn_rate') = (slo_id IS NOT NULL));
