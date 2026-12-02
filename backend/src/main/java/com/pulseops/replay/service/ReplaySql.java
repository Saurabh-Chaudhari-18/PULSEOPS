package com.pulseops.replay.service;

/** SQL of replays (ADR-038); parameter order documented per query. */
final class ReplaySql {

    private ReplaySql() {
    }

    static final String RUN_COLUMNS = """
            r.id, r.project_id, p.name AS project_name, r.service_id, s.name AS service_name, r.period_from,
            r.period_to, r.sensitivity, r.status, r.cancel_requested, r.minutes_total, r.minutes_done,
            r.summary::text AS summary, r.error, r.created_at, r.started_at, r.finished_at,
            u.full_name AS created_by_name
            """;

    static final String RUN_FROM = """
            FROM replay_runs r
            LEFT JOIN projects p ON p.id = r.project_id
            LEFT JOIN services s ON s.id = r.service_id
            LEFT JOIN users u ON u.id = r.created_by
            """;

    /** Newest first. org, limit. */
    static final String LIST = "SELECT " + RUN_COLUMNS + RUN_FROM + """
            WHERE r.organization_id = ?
            ORDER BY r.created_at DESC
            LIMIT ?
            """;

    /** org, id. */
    static final String GET = "SELECT " + RUN_COLUMNS + RUN_FROM + "WHERE r.organization_id = ? AND r.id = ?";

    /**
     * Runs nobody is working on any more (the server stopped or restarted) become failed. org,
     * ids held by this instance (uuid[]), seconds without a heartbeat.
     */
    static final String MARK_STALE = """
            UPDATE replay_runs SET status = 'failed', finished_at = now(),
                   error = 'Interrupted: the server stopped while the replay ran. Run it again.'
            WHERE organization_id = ? AND status IN ('queued', 'running') AND NOT (id = ANY (?::uuid[]))
              AND heartbeat_at < now() - make_interval(secs => ?)
            """;

    /** org, project (nullable), service (nullable). */
    static final String PROJECT_OF = """
            SELECT p.id FROM projects p WHERE p.organization_id = ? AND p.id = ? AND p.deleted_at IS NULL
            """;

    /** org, service. */
    static final String SERVICE_OF = """
            SELECT s.project_id FROM services s WHERE s.organization_id = ? AND s.id = ? AND s.deleted_at IS NULL
            """;

    /**
     * Active services in scope with requests or database calls in the period. org, project ×2,
     * service ×2, from, to, from, to.
     */
    static final String SERVICES = """
            SELECT s.id, s.project_id, s.name
            FROM services s
            WHERE s.organization_id = ? AND s.deleted_at IS NULL AND s.status = 'active'
              AND (?::uuid IS NULL OR s.project_id = ?)
              AND (?::uuid IS NULL OR s.id = ?)
              AND (EXISTS (SELECT 1 FROM api_metrics m
                           WHERE m.organization_id = s.organization_id AND m.service_id = s.id
                             AND m.bucket_start >= ? AND m.bucket_start < ?)
                   OR EXISTS (SELECT 1 FROM database_operations d
                              WHERE d.organization_id = s.organization_id AND d.service_id = s.id
                                AND d.occurred_at >= ? AND d.occurred_at < ?))
            ORDER BY s.name
            """;

    /**
     * org, project, service, from, to, sensitivity, minutes total, created by. Fails on the
     * one-active-replay index when the organization already has one queued or running.
     */
    static final String INSERT = """
            INSERT INTO replay_runs (organization_id, project_id, service_id, period_from, period_to, sensitivity,
                                     minutes_total, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """;

    /** Keeps the newest finished replays. org, org, how many to keep. */
    static final String PRUNE = """
            DELETE FROM replay_runs
            WHERE organization_id = ? AND status IN ('done', 'failed', 'cancelled')
              AND id NOT IN (SELECT id FROM replay_runs WHERE organization_id = ? ORDER BY created_at DESC LIMIT ?)
            """;

    /** Takes a queued run. org, id. */
    static final String CLAIM = """
            UPDATE replay_runs SET status = 'running', started_at = now(), heartbeat_at = now()
            WHERE organization_id = ? AND id = ? AND status = 'queued' AND NOT cancel_requested
            RETURNING period_from, period_to, project_id, service_id, sensitivity
            """;

    /** minutes done, org, id. Returns whether cancellation was asked for. */
    static final String PROGRESS = """
            UPDATE replay_runs SET minutes_done = ?, heartbeat_at = now()
            WHERE organization_id = ? AND id = ?
            RETURNING cancel_requested
            """;

    /** Keeps a waiting run alive. org, id. */
    static final String HEARTBEAT = """
            UPDATE replay_runs SET heartbeat_at = now()
            WHERE organization_id = ? AND id = ? AND status IN ('queued', 'running')
            """;

    /** status, error, summary json, minutes done, org, id. */
    static final String FINISH = """
            UPDATE replay_runs SET status = ?, error = ?, summary = ?::jsonb, minutes_done = ?, finished_at = now(),
                                   heartbeat_at = now()
            WHERE organization_id = ? AND id = ? AND status IN ('queued', 'running')
            """;

    /** A queued run stops at once; a running one at its next step. org, id. */
    static final String REQUEST_CANCEL = """
            UPDATE replay_runs SET cancel_requested = true
            WHERE organization_id = ? AND id = ? AND status IN ('queued', 'running')
            """;

    /** org, id. */
    static final String CANCEL_QUEUED = """
            UPDATE replay_runs SET status = 'cancelled', finished_at = now()
            WHERE organization_id = ? AND id = ? AND status = 'queued'
            """;

    /** Finished runs only. org, id. */
    static final String DELETE = """
            DELETE FROM replay_runs WHERE organization_id = ? AND id = ? AND status IN ('done', 'failed', 'cancelled')
            """;

    /** id, run, org, project, title, summary, severity, started, ended, analysis json. */
    static final String INSERT_INCIDENT = """
            INSERT INTO replay_incidents (id, run_id, organization_id, project_id, title, summary, severity, started_at,
                                          ended_at, analysis)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """;

    /**
     * id, run, org, incident, service, metric, scope, type, severity, observed, expected, score,
     * reason, detected, last seen, window start, window end, ended, occurrences, evidence json.
     */
    static final String INSERT_ANOMALY = """
            INSERT INTO replay_anomalies (id, run_id, organization_id, incident_id, service_id, metric, scope,
                                          anomaly_type, severity, observed_value, expected_value, score, reason,
                                          detected_at, last_seen_at, window_start, window_end, ended_at, occurrences,
                                          evidence)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """;

    /** org, run. */
    static final String INCIDENTS = """
            SELECT i.id, i.project_id, p.name AS project_name, i.title, i.summary, i.severity, i.started_at,
                   i.ended_at, i.analysis::text AS analysis
            FROM replay_incidents i
            JOIN projects p ON p.id = i.project_id
            WHERE i.organization_id = ? AND i.run_id = ?
            ORDER BY i.started_at, i.id
            """;

    /** org, run. */
    static final String ANOMALIES = """
            SELECT a.id, a.incident_id, a.service_id, s.name AS service_name, a.metric, a.scope, a.anomaly_type,
                   a.severity, a.observed_value, a.expected_value, a.score, a.reason, a.detected_at, a.last_seen_at,
                   a.window_start, a.window_end, a.ended_at, a.occurrences
            FROM replay_anomalies a
            JOIN services s ON s.id = a.service_id
            WHERE a.organization_id = ? AND a.run_id = ?
            ORDER BY a.detected_at, a.id
            """;
}
