-- PulseOps V15: retention cleanup support (Phase 17, ADR-029).

-- The cleanup job lists organizations the same way detection lists services (V12): a
-- SELECT-only policy that applies only while the transaction-local app.discovery is 'on'.
-- It then deletes each organization's expired rows under that organization's tenant context.
CREATE POLICY org_discovery ON organizations FOR SELECT
    USING (current_setting('app.discovery', true) = 'on');

-- Index for deleting expired REST telemetry events per organization.
CREATE INDEX telemetry_events_org_time_idx ON telemetry_events (organization_id, occurred_at);

-- Retention may also be set for alert history (alert events and their deliveries).
ALTER TABLE data_retention_policies DROP CONSTRAINT data_retention_policies_data_type_check;
ALTER TABLE data_retention_policies ADD CONSTRAINT data_retention_policies_data_type_check
    CHECK (data_type IN ('telemetry_events', 'api_metrics', 'application_logs', 'distributed_traces',
                         'database_operations', 'metric_points', 'anomalies', 'alert_history'));
