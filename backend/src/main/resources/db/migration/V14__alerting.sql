-- PulseOps V14: alert rules, notification channels, alert history (Phase 15, ADR-028).

-- 1. Notification channels: where alerts go. target = email address or webhook URL. Webhook URLs
--    often embed a secret (e.g. Slack incoming webhooks), so the API never returns them in full.
CREATE TABLE notification_channels (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id      uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    name                 text NOT NULL CHECK (length(trim(name)) BETWEEN 2 AND 120),
    type                 text NOT NULL CHECK (type IN ('email', 'webhook', 'slack')),
    target               text NOT NULL CHECK (length(target) BETWEEN 3 AND 2000),
    enabled              bool NOT NULL DEFAULT true,
    created_by           uuid REFERENCES users(id) ON DELETE SET NULL,
    last_delivery_at     timestamptz,
    last_delivery_status text CHECK (last_delivery_status IN ('sent', 'failed')),
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX notification_channels_name_uq ON notification_channels (organization_id, lower(name));
CREATE TRIGGER notification_channels_updated_at BEFORE UPDATE ON notification_channels
    FOR EACH ROW EXECUTE FUNCTION pulseops_set_updated_at();
ALTER TABLE notification_channels ENABLE ROW LEVEL SECURITY;
ALTER TABLE notification_channels FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification_channels
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

-- 2. Which channels a rule notifies.
CREATE TABLE alert_rule_channels (
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    rule_id         uuid NOT NULL REFERENCES alert_rules(id) ON DELETE CASCADE,
    channel_id      uuid NOT NULL REFERENCES notification_channels(id) ON DELETE CASCADE,
    PRIMARY KEY (rule_id, channel_id)
);
CREATE INDEX alert_rule_channels_channel_idx ON alert_rule_channels (channel_id);
ALTER TABLE alert_rule_channels ENABLE ROW LEVEL SECURITY;
ALTER TABLE alert_rule_channels FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON alert_rule_channels
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

-- 3. Rules: a minimum of requests before rate/latency rules judge, a description, resolve
--    notifications, evaluation bookkeeping, and incident-opened rules.
ALTER TABLE alert_rules DROP CONSTRAINT alert_rules_metric_check;
ALTER TABLE alert_rules ADD CONSTRAINT alert_rules_metric_check
    CHECK (metric IN ('error_rate', 'p95_latency', 'p99_latency', 'avg_latency', 'request_rate', 'availability',
                      'db_duration', 'service_unavailable', 'incident_opened'));
ALTER TABLE alert_rules
    ADD COLUMN description       text CHECK (length(description) <= 1000),
    ADD COLUMN min_requests      int NOT NULL DEFAULT 20 CHECK (min_requests BETWEEN 0 AND 1000000),
    ADD COLUMN notify_on_resolve bool NOT NULL DEFAULT true,
    ADD COLUMN last_evaluated_at timestamptz;

-- The evaluator finds organizations with enabled rules the same way detection finds services
-- (V12): a SELECT-only policy active only while the transaction-local app.discovery is 'on'.
CREATE POLICY alert_rule_discovery ON alert_rules FOR SELECT
    USING (current_setting('app.discovery', true) = 'on');

-- 4. Alert history: one row per firing episode of a rule for a service (or an incident).
CREATE TABLE alert_events (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    rule_id         uuid NOT NULL REFERENCES alert_rules(id) ON DELETE CASCADE,
    service_id      uuid REFERENCES services(id) ON DELETE CASCADE,
    incident_id     uuid REFERENCES incidents(id) ON DELETE CASCADE,
    state           text NOT NULL CHECK (state IN ('firing', 'resolved')),
    severity        text NOT NULL CHECK (severity IN ('critical', 'high', 'medium', 'low')),
    observed_value  double precision,
    threshold       double precision,
    message         text NOT NULL CHECK (length(message) <= 1000),
    started_at      timestamptz NOT NULL,
    last_value_at   timestamptz,
    resolved_at     timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK ((state = 'resolved') = (resolved_at IS NOT NULL))
);
CREATE UNIQUE INDEX alert_events_firing_uq ON alert_events (rule_id, service_id, incident_id) NULLS NOT DISTINCT
    WHERE state = 'firing';
CREATE INDEX alert_events_org_time_idx ON alert_events (organization_id, started_at DESC);
CREATE INDEX alert_events_rule_idx ON alert_events (rule_id, started_at DESC);
ALTER TABLE alert_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE alert_events FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON alert_events
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

-- 5. Deliveries: per alert event and channel, with retries; test sends have no rule.
ALTER TABLE alert_notifications ALTER COLUMN rule_id DROP NOT NULL;
ALTER TABLE alert_notifications DROP CONSTRAINT alert_notifications_channel_check;
ALTER TABLE alert_notifications ADD CONSTRAINT alert_notifications_channel_check
    CHECK (channel IN ('email', 'webhook', 'slack', 'log'));
ALTER TABLE alert_notifications
    ADD COLUMN alert_event_id uuid REFERENCES alert_events(id) ON DELETE CASCADE,
    ADD COLUMN channel_id     uuid REFERENCES notification_channels(id) ON DELETE SET NULL,
    ADD COLUMN kind           text NOT NULL DEFAULT 'firing' CHECK (kind IN ('firing', 'resolved', 'test')),
    ADD COLUMN attempts       int NOT NULL DEFAULT 0 CHECK (attempts >= 0);
CREATE INDEX alert_notifications_event_idx ON alert_notifications (alert_event_id);
CREATE INDEX alert_notifications_pending_idx ON alert_notifications (organization_id, created_at) WHERE status <> 'sent';
