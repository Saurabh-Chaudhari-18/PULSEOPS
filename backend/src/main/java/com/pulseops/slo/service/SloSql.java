package com.pulseops.slo.service;

/** SQL of service level objectives. Every statement runs under tenant RLS. */
final class SloSql {

    private SloSql() {
    }

    private static final String VIEW = """
            SELECT o.id, o.organization_id, o.name, o.description, o.project_id, p.name AS project_name, o.service_id, s.name AS service_name,
                   o.objective, o.target_percent, o.latency_threshold_ms, o.window_days, o.http_method, o.route_template,
                   o.created_at, o.updated_at,
                   (SELECT count(*) FROM alert_rules r WHERE r.slo_id = o.id) AS alert_rules
            FROM slos o
            JOIN projects p ON p.id = o.project_id
            JOIN services s ON s.id = o.service_id
            WHERE o.organization_id = ? AND s.deleted_at IS NULL
            """;

    /** org, project ×2, service ×2. */
    static final String LIST = VIEW + """
              AND (?::uuid IS NULL OR o.project_id = ?)
              AND (?::uuid IS NULL OR o.service_id = ?)
            ORDER BY lower(p.name), lower(s.name), lower(o.name)
            LIMIT 500
            """;

    /** org, slo. */
    static final String GET = VIEW + " AND o.id = ?";

    /** org, service: the service's project, if the service is live. */
    static final String SERVICE_PROJECT = """
            SELECT project_id FROM services WHERE organization_id = ? AND id = ? AND deleted_at IS NULL
            """;

    /** org, project, service, name, description, objective, target, threshold, window, method, route, user. */
    static final String INSERT = """
            INSERT INTO slos (organization_id, project_id, service_id, name, description, objective, target_percent,
                              latency_threshold_ms, window_days, http_method, route_template, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """;

    /** project, service, name, description, objective, target, threshold, window, method, route, id, org. */
    static final String UPDATE = """
            UPDATE slos SET project_id = ?, service_id = ?, name = ?, description = ?, objective = ?, target_percent = ?,
                   latency_threshold_ms = ?, window_days = ?, http_method = ?, route_template = ?
            WHERE id = ? AND organization_id = ?
            """;

    /** org, slo. */
    static final String DELETE = "DELETE FROM slos WHERE organization_id = ? AND id = ?";

    /** org, slo: the burn-rate rules attached to an SLO. */
    static final String RULES = """
            SELECT id, name, threshold, window_seconds, severity, enabled,
                   (SELECT count(*) FROM alert_events e WHERE e.rule_id = r.id AND e.state = 'firing') AS firing
            FROM alert_rules r
            WHERE organization_id = ? AND slo_id = ?
            ORDER BY window_seconds, lower(name)
            """;

    /**
     * Requests of a service (or one endpoint) in [from, to): all of them, the 5xx among them, and
     * for latency the requests with a recorded duration and the ones in the first {@code k}
     * histogram buckets (no slower than the threshold).
     * k, org, service, method ×2, route, from, to.
     */
    private static final String COUNT_COLUMNS = """
            coalesce(sum(m.request_count), 0) AS requests,
            coalesce(sum(m.error_count), 0) AS errors,
            coalesce(sum(h.measured), 0) AS measured,
            coalesce(sum(h.fast), 0) AS fast
            """;

    private static final String COUNT_FROM = """
            FROM api_metrics m
            CROSS JOIN LATERAL (SELECT coalesce(sum(b), 0) AS measured, coalesce(sum(b) FILTER (WHERE i <= ?), 0) AS fast
                                FROM unnest(m.duration_buckets) WITH ORDINALITY AS u(b, i)) h
            WHERE m.organization_id = ? AND m.service_id = ?
              AND (?::text IS NULL OR (m.http_method = ? AND m.route_template = ?))
              AND m.bucket_start >= ? AND m.bucket_start < ?
            """;

    static final String COUNTS = "SELECT " + COUNT_COLUMNS + ", min(m.bucket_start) AS first_bucket " + COUNT_FROM;

    /** step (seconds), origin, then the COUNTS parameters. */
    static final String SERIES = "SELECT date_bin(make_interval(secs => ?), m.bucket_start, ?::timestamptz) AS t, "
            + COUNT_COLUMNS + COUNT_FROM + " GROUP BY 1 ORDER BY 1";
}
