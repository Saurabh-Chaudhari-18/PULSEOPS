-- PulseOps V19: error tracking — error log lines grouped into issues (ADR-036).
--
-- Every ERROR or FATAL log line (exceptions recorded on spans, log records, REST error events)
-- gets a fingerprint at ingestion: the exception type and its top application stack frames, or
-- the logger and the shape of the message. Lines with the same fingerprint in one service are
-- one issue, which people resolve, ignore or assign. A resolved issue that happens again is
-- reopened as a regression.

ALTER TABLE application_logs ADD COLUMN fingerprint text CHECK (fingerprint ~ '^[0-9a-f]{32}$');
CREATE INDEX application_logs_fingerprint_idx ON application_logs (service_id, fingerprint, occurred_at DESC)
    WHERE fingerprint IS NOT NULL;

CREATE TABLE error_issues (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    project_id        uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    service_id        uuid NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    fingerprint       text NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{32}$'),
    kind              text NOT NULL CHECK (kind IN ('exception', 'log')),
    exception_type    text CHECK (length(exception_type) <= 300),
    title             text NOT NULL CHECK (length(title) BETWEEN 1 AND 300),
    culprit           text CHECK (length(culprit) <= 300),
    sample_message    text CHECK (length(sample_message) <= 4000),
    sample_stacktrace text CHECK (length(sample_stacktrace) <= 16000),
    sample_trace_id   text CHECK (sample_trace_id ~ '^[0-9a-f]{32}$'),
    occurrences       bigint NOT NULL DEFAULT 0 CHECK (occurrences >= 0),
    first_seen_at     timestamptz NOT NULL,
    last_seen_at      timestamptz NOT NULL,
    first_version     text CHECK (length(first_version) <= 128),
    last_version      text CHECK (length(last_version) <= 128),
    status            text NOT NULL DEFAULT 'unresolved' CHECK (status IN ('unresolved', 'resolved', 'ignored')),
    resolved_at       timestamptz,
    resolved_by       uuid REFERENCES users(id) ON DELETE SET NULL,
    regressed_at      timestamptz,
    regressions       int NOT NULL DEFAULT 0 CHECK (regressions >= 0),
    assignee_id       uuid REFERENCES users(id) ON DELETE SET NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (service_id, fingerprint),
    CHECK ((status = 'resolved') = (resolved_at IS NOT NULL))
);
CREATE INDEX error_issues_org_seen_idx ON error_issues (organization_id, last_seen_at DESC);
CREATE TRIGGER error_issues_updated_at BEFORE UPDATE ON error_issues
    FOR EACH ROW EXECUTE FUNCTION pulseops_set_updated_at();
ALTER TABLE error_issues ENABLE ROW LEVEL SECURITY;
ALTER TABLE error_issues FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON error_issues
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

-- Occurrences per issue and hour: trends and counts for any period without reading raw logs.
CREATE TABLE error_issue_counts (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    issue_id        uuid NOT NULL REFERENCES error_issues(id) ON DELETE CASCADE,
    bucket_start    timestamptz NOT NULL,
    occurrences     bigint NOT NULL CHECK (occurrences >= 0),
    UNIQUE (issue_id, bucket_start)
);
CREATE INDEX error_issue_counts_org_time_idx ON error_issue_counts (organization_id, bucket_start);
ALTER TABLE error_issue_counts ENABLE ROW LEVEL SECURITY;
ALTER TABLE error_issue_counts FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON error_issue_counts
    USING (organization_id = pulseops_current_org_id())
    WITH CHECK (organization_id = pulseops_current_org_id());

-- Retention: hourly counts like metrics; issues once they have not happened for the period.
ALTER TABLE data_retention_policies DROP CONSTRAINT data_retention_policies_data_type_check;
ALTER TABLE data_retention_policies ADD CONSTRAINT data_retention_policies_data_type_check
    CHECK (data_type IN ('telemetry_events', 'api_metrics', 'application_logs', 'distributed_traces',
                         'database_operations', 'metric_points', 'anomalies', 'alert_history',
                         'error_issue_counts', 'error_issues'));
