-- PulseOps V16: deployments — which version of each service is running since when (ADR-031).
--
-- Rows come from three places:
--   detected : a service.version reported by OpenTelemetry that was not running before
--   api      : announced by a CI/CD pipeline with an integration key
--   manual   : recorded by a person in the web app
-- last_seen_at is when telemetry from this version last arrived (kept to the nearest few
-- minutes); it tells a rollback (an old version coming back after a gap) from a rolling
-- update (old and new versions reporting side by side).
CREATE TABLE deployments (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    project_id      uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    service_id      uuid NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    version         text NOT NULL CHECK (length(version) BETWEEN 1 AND 128),
    environment     text CHECK (length(environment) BETWEEN 1 AND 64),
    source          text NOT NULL CHECK (source IN ('detected', 'api', 'manual')),
    description     text CHECK (length(description) <= 1000),
    commit_sha      text CHECK (commit_sha ~ '^[0-9a-f]{7,64}$'),
    deployed_at     timestamptz NOT NULL,
    last_seen_at    timestamptz,
    created_by      uuid REFERENCES users(id) ON DELETE SET NULL,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX deployments_service_time_idx ON deployments (service_id, deployed_at DESC);
CREATE INDEX deployments_service_version_idx ON deployments (service_id, version, deployed_at DESC);
CREATE INDEX deployments_org_time_idx ON deployments (organization_id, deployed_at DESC);

ALTER TABLE deployments ENABLE ROW LEVEL SECURITY;
ALTER TABLE deployments FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON deployments
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());
