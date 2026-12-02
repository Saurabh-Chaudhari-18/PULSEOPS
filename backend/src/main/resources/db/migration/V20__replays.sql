-- PulseOps V20: replay, detection over a past period (ADR-038).
--
-- A replay runs anomaly detection minute by minute over telemetry that is already stored, as if
-- it were arriving live, and groups what it finds the way incidents are grouped. Its results live
-- in their own tables: live anomalies, incidents, alerts and analytics are never touched, nobody
-- is notified, and deleting a replay deletes everything it found.
CREATE TABLE replay_runs (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    project_id      uuid REFERENCES projects(id) ON DELETE CASCADE,
    service_id      uuid REFERENCES services(id) ON DELETE CASCADE,
    period_from     timestamptz NOT NULL,
    period_to       timestamptz NOT NULL,
    sensitivity     text NOT NULL CHECK (sensitivity IN ('low', 'medium', 'high')),
    status          text NOT NULL DEFAULT 'queued'
                    CHECK (status IN ('queued', 'running', 'done', 'failed', 'cancelled')),
    cancel_requested boolean NOT NULL DEFAULT false,
    minutes_total   int NOT NULL CHECK (minutes_total > 0),
    minutes_done    int NOT NULL DEFAULT 0 CHECK (minutes_done >= 0),
    summary         jsonb NOT NULL DEFAULT '{}'::jsonb,
    error           text CHECK (length(error) <= 500),
    created_by      uuid REFERENCES users(id) ON DELETE SET NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    started_at      timestamptz,
    finished_at     timestamptz,
    heartbeat_at    timestamptz NOT NULL DEFAULT now(),
    CHECK (period_to > period_from),
    CHECK ((status IN ('done', 'failed', 'cancelled')) = (finished_at IS NOT NULL)),
    CHECK (status <> 'failed' OR error IS NOT NULL)
);
-- One replay at a time per organization: replays read a lot of telemetry.
CREATE UNIQUE INDEX replay_runs_one_active ON replay_runs (organization_id) WHERE status IN ('queued', 'running');
CREATE INDEX replay_runs_org_created ON replay_runs (organization_id, created_at DESC);

-- What a replay grouped into incidents: when each started and ended, and its root-cause analysis.
CREATE TABLE replay_incidents (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id          uuid NOT NULL REFERENCES replay_runs(id) ON DELETE CASCADE,
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    project_id      uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    title           text NOT NULL CHECK (length(title) BETWEEN 1 AND 300),
    summary         text,
    severity        text NOT NULL CHECK (severity IN ('low', 'medium', 'high', 'critical')),
    started_at      timestamptz NOT NULL,
    ended_at        timestamptz,
    analysis        jsonb NOT NULL DEFAULT '{}'::jsonb,
    CHECK (ended_at IS NULL OR ended_at >= started_at)
);
CREATE INDEX replay_incidents_run_idx ON replay_incidents (run_id, started_at);

-- Every anomaly a replay found, with the minute detection first saw it.
CREATE TABLE replay_anomalies (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id          uuid NOT NULL REFERENCES replay_runs(id) ON DELETE CASCADE,
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    incident_id     uuid REFERENCES replay_incidents(id) ON DELETE CASCADE,
    service_id      uuid NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    metric          text NOT NULL,
    scope           text NOT NULL CHECK (length(scope) <= 300),
    anomaly_type    text NOT NULL,
    severity        text NOT NULL CHECK (severity IN ('low', 'medium', 'high', 'critical')),
    observed_value  double precision,
    expected_value  double precision,
    score           double precision NOT NULL DEFAULT 0,
    reason          text,
    detected_at     timestamptz NOT NULL,
    last_seen_at    timestamptz NOT NULL,
    window_start    timestamptz NOT NULL,
    window_end      timestamptz NOT NULL,
    ended_at        timestamptz,
    occurrences     int NOT NULL DEFAULT 1 CHECK (occurrences >= 1),
    evidence        jsonb NOT NULL DEFAULT '{}'::jsonb,
    CHECK (last_seen_at >= detected_at)
);
CREATE INDEX replay_anomalies_run_idx ON replay_anomalies (run_id, detected_at);
CREATE INDEX replay_anomalies_incident_idx ON replay_anomalies (incident_id) WHERE incident_id IS NOT NULL;

ALTER TABLE replay_runs ENABLE ROW LEVEL SECURITY;
ALTER TABLE replay_runs FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON replay_runs
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

ALTER TABLE replay_incidents ENABLE ROW LEVEL SECURITY;
ALTER TABLE replay_incidents FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON replay_incidents
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

ALTER TABLE replay_anomalies ENABLE ROW LEVEL SECURITY;
ALTER TABLE replay_anomalies FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON replay_anomalies
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());
