package com.pulseops.rca.service;

/** SQL of the root-cause analysis. Every statement runs under the tenant's RLS context. */
final class RcaSql {

    private RcaSql() {
    }

    /** org, incident. */
    static final String INCIDENT = """
            SELECT i.id, i.project_id, i.service_id, i.title, i.summary, i.status, i.severity, i.detected_at,
                   i.resolved_at, i.closed_at, i.resolution_notes
            FROM incidents i
            WHERE i.organization_id = ? AND i.id = ?
            """;

    /** org, incident. */
    static final String ANOMALIES = """
            SELECT a.service_id, s.name AS service_name, a.metric, a.scope, a.severity, a.reason, a.window_start
            FROM incident_anomalies ia
            JOIN anomalies a ON a.id = ia.anomaly_id
            JOIN services s ON s.id = a.service_id
            WHERE ia.organization_id = ? AND ia.incident_id = ?
            ORDER BY a.window_start
            """;

    /** org, service. */
    static final String SERVICE_NAME = "SELECT name FROM services WHERE organization_id = ? AND id = ?";

    /**
     * Warning-and-worse log lines of one service across baseline and incident period, newest first.
     * now-start, org, service, baseline-start, end.
     */
    static final String LOG_LINES = """
            SELECT level, message, trace_id, occurred_at >= ? AS in_period
            FROM application_logs
            WHERE organization_id = ? AND service_id = ? AND level IN ('WARN', 'ERROR', 'FATAL')
              AND occurred_at >= ? AND occurred_at < ?
            ORDER BY occurred_at DESC
            LIMIT 4000
            """;

    /**
     * Outbound non-database client calls by name, compared across the two periods.
     * now-start ×5, org, service, baseline-start, end.
     */
    static final String DEPENDENCIES = """
            SELECT name,
                   count(*) FILTER (WHERE start_time >= ?) AS calls_now,
                   count(*) FILTER (WHERE start_time >= ? AND status_code = 'ERROR') AS errors_now,
                   percentile_cont(0.95) WITHIN GROUP (ORDER BY duration_ms) FILTER (WHERE start_time >= ?) AS p95_now,
                   percentile_cont(0.95) WITHIN GROUP (ORDER BY duration_ms) FILTER (WHERE start_time < ?) AS p95_base,
                   (array_agg(trace_id ORDER BY duration_ms DESC) FILTER (WHERE start_time >= ?))[1] AS slowest_trace
            FROM distributed_traces
            WHERE organization_id = ? AND service_id = ? AND kind = 'CLIENT'
              AND NOT (jsonb_exists(attributes, 'db.system') OR jsonb_exists(attributes, 'db.system.name'))
              AND start_time >= ? AND start_time < ?
            GROUP BY name
            ORDER BY calls_now DESC
            LIMIT 20
            """;

    /** org, service, from, to: deployments of the service in the window, newest first, with the version before. */
    static final String DEPLOYMENTS = """
            SELECT d.version, d.environment, d.source, d.commit_sha, d.deployed_at,
                   (SELECT p.version FROM deployments p
                    WHERE p.organization_id = d.organization_id AND p.service_id = d.service_id
                      AND (p.deployed_at, p.created_at) < (d.deployed_at, d.created_at)
                    ORDER BY p.deployed_at DESC, p.created_at DESC
                    LIMIT 1) AS previous_version
            FROM deployments d
            WHERE d.organization_id = ? AND d.service_id = ? AND d.deployed_at >= ? AND d.deployed_at < ?
            ORDER BY d.deployed_at DESC, d.created_at DESC
            LIMIT 5
            """;

    /** org, incident: the stored hypotheses and matches, best first. */
    static final String RECOMMENDATIONS = """
            SELECT id, kind, title, description, confidence, rank, evidence::text AS evidence, created_at
            FROM incident_recommendations
            WHERE organization_id = ? AND incident_id = ?
            ORDER BY kind, rank
            """;

    /** org, incident. */
    static final String PREVIOUS_TOP = """
            SELECT evidence ->> 'code'
            FROM incident_recommendations
            WHERE organization_id = ? AND incident_id = ? AND kind = 'root_cause_hypothesis'
            ORDER BY rank
            LIMIT 1
            """;

    /** org, incident. */
    static final String DELETE_GENERATED = """
            DELETE FROM incident_recommendations
            WHERE organization_id = ? AND incident_id = ? AND kind IN ('root_cause_hypothesis', 'historical_match')
            """;

    /** org, incident, kind, title, description, confidence, rank, evidence. */
    static final String INSERT = """
            INSERT INTO incident_recommendations (organization_id, incident_id, kind, title, description, confidence,
                                                  rank, evidence)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """;

    /** org, incident, type, actor, old, new, details. */
    static final String EVENT = """
            INSERT INTO incident_events (organization_id, incident_id, event_type, actor_id, old_value, new_value,
                                         details, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, clock_timestamp())
            """;

    /**
     * Resolved or closed incidents of the organization from the last year, as text to compare:
     * title, summary, notes, linked anomaly metrics and stored hypothesis titles. org, incident.
     */
    static final String HISTORY = """
            SELECT i.id, i.title, i.severity, i.status, i.resolved_at, i.resolution_notes,
                   concat_ws(' ', i.title, i.summary, i.resolution_notes,
                       (SELECT string_agg(a.metric || ' ' || a.scope || ' ' || coalesce(s.name, ''), ' ')
                          FROM incident_anomalies ia JOIN anomalies a ON a.id = ia.anomaly_id
                          LEFT JOIN services s ON s.id = a.service_id
                         WHERE ia.incident_id = i.id),
                       (SELECT string_agg(r.title || ' ' || coalesce(r.evidence ->> 'code', ''), ' ')
                          FROM incident_recommendations r
                         WHERE r.incident_id = i.id AND r.kind = 'root_cause_hypothesis')) AS document
            FROM incidents i
            WHERE i.organization_id = ? AND i.id <> ? AND i.status IN ('resolved', 'closed')
              AND i.detected_at >= now() - interval '365 days'
            ORDER BY i.detected_at DESC
            LIMIT 500
            """;

    /**
     * Active incidents whose analysis is missing or older than their latest linked anomaly, and not
     * analysed in the last five minutes. org.
     */
    static final String STALE = """
            SELECT i.id
            FROM incidents i
            WHERE i.organization_id = ? AND i.status IN ('open', 'investigating', 'acknowledged')
              AND NOT EXISTS (SELECT 1 FROM incident_recommendations r
                               WHERE r.incident_id = i.id AND r.kind = 'root_cause_hypothesis'
                                 AND r.created_at > now() - interval '5 minutes')
              AND (NOT EXISTS (SELECT 1 FROM incident_recommendations r
                                WHERE r.incident_id = i.id AND r.kind = 'root_cause_hypothesis')
                   OR (SELECT max(e.created_at) FROM incident_events e
                        WHERE e.incident_id = i.id AND e.event_type = 'anomaly_linked')
                      > (SELECT max(r.created_at) FROM incident_recommendations r
                          WHERE r.incident_id = i.id AND r.kind = 'root_cause_hypothesis'))
            ORDER BY i.detected_at DESC
            LIMIT 5
            """;

    /** Services of a project, for an incident not tied to one service. org, project. */
    static final String PROJECT_SERVICES = """
            SELECT id, name FROM services
            WHERE organization_id = ? AND project_id = ? AND deleted_at IS NULL AND status = 'active'
            ORDER BY name
            LIMIT 10
            """;
}
