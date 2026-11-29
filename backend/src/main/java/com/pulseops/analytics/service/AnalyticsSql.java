package com.pulseops.analytics.service;

/** Aggregates over incidents, anomalies and alerts for the analytics dashboard (tenant RLS applies). */
final class AnalyticsSql {

    private AnalyticsSql() {
    }

    /** org, from, to: incidents detected in the window, with acknowledgement and resolution times (seconds). */
    static final String INCIDENT_STATS = """
            SELECT count(*) AS opened,
                   count(*) FILTER (WHERE source = 'automatic') AS automatic,
                   count(*) FILTER (WHERE severity = 'critical') AS critical,
                   count(*) FILTER (WHERE severity = 'high') AS high,
                   count(*) FILTER (WHERE severity = 'medium') AS medium,
                   count(*) FILTER (WHERE severity = 'low') AS low,
                   count(*) FILTER (WHERE status IN ('resolved', 'closed')) AS resolved,
                   avg(extract(epoch FROM acknowledged_at - detected_at)) FILTER (WHERE acknowledged_at IS NOT NULL) AS mtta_avg,
                   percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM acknowledged_at - detected_at))
                       FILTER (WHERE acknowledged_at IS NOT NULL) AS mtta_median,
                   count(*) FILTER (WHERE acknowledged_at IS NOT NULL) AS acknowledged,
                   avg(extract(epoch FROM resolved_at - detected_at)) FILTER (WHERE resolved_at IS NOT NULL) AS mttr_avg,
                   percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM resolved_at - detected_at))
                       FILTER (WHERE resolved_at IS NOT NULL) AS mttr_median
            FROM incidents
            WHERE organization_id = ? AND detected_at >= ? AND detected_at < ?
            """;

    /** org: incidents active right now. */
    static final String ACTIVE_NOW = """
            SELECT count(*) FROM incidents
            WHERE organization_id = ? AND status IN ('open', 'investigating', 'acknowledged')
            """;

    /** step ×2, org, from, to, step ×2, org, from, to: incidents opened and resolved per step. */
    static final String INCIDENT_SERIES = """
            SELECT t, sum(opened) AS opened, sum(resolved) AS resolved FROM (
                SELECT to_timestamp(floor(extract(epoch FROM detected_at) / ?) * ?) AS t, 1 AS opened, 0 AS resolved
                FROM incidents WHERE organization_id = ? AND detected_at >= ? AND detected_at < ?
                UNION ALL
                SELECT to_timestamp(floor(extract(epoch FROM resolved_at) / ?) * ?), 0, 1
                FROM incidents WHERE organization_id = ? AND resolved_at >= ? AND resolved_at < ?
            ) x
            GROUP BY t
            """;

    /** org, from, to: services involved in incidents (their own service or a linked anomaly's). */
    static final String SERVICES_BY_INCIDENTS = """
            SELECT s.id, s.name, count(DISTINCT i.id) AS incidents
            FROM incidents i
            JOIN LATERAL (
                SELECT i.service_id AS sid
                UNION
                SELECT a.service_id FROM incident_anomalies ia JOIN anomalies a ON a.id = ia.anomaly_id
                WHERE ia.incident_id = i.id
            ) x ON x.sid IS NOT NULL
            JOIN services s ON s.id = x.sid
            WHERE i.organization_id = ? AND i.detected_at >= ? AND i.detected_at < ?
            GROUP BY s.id, s.name
            ORDER BY incidents DESC, s.name
            LIMIT 20
            """;

    /** org, from, to: anomalies detected in the window by metric. */
    static final String ANOMALIES_BY_METRIC = """
            SELECT metric, count(*) AS total,
                   count(*) FILTER (WHERE severity IN ('critical', 'high')) AS serious
            FROM anomalies
            WHERE organization_id = ? AND detected_at >= ? AND detected_at < ?
            GROUP BY metric
            ORDER BY total DESC
            """;

    /** org, from, to: anomalies per service. */
    static final String ANOMALIES_BY_SERVICE = """
            SELECT service_id, count(*) AS total FROM anomalies
            WHERE organization_id = ? AND detected_at >= ? AND detected_at < ?
            GROUP BY service_id
            """;

    /** org, from, to: leading root-cause hypothesis of incidents detected in the window. */
    static final String LEADING_CAUSES = """
            SELECT r.evidence ->> 'code' AS code, min(r.title) AS title, count(*) AS incidents
            FROM incident_recommendations r
            JOIN incidents i ON i.id = r.incident_id
            WHERE r.organization_id = ? AND r.kind = 'root_cause_hypothesis' AND r.rank = 0
              AND i.detected_at >= ? AND i.detected_at < ?
            GROUP BY r.evidence ->> 'code'
            ORDER BY incidents DESC
            LIMIT 10
            """;

    /** org, from, to: alerts that started in the window, by rule. */
    static final String ALERTS_BY_RULE = """
            SELECT r.id, r.name, r.severity, count(*) AS fired,
                   avg(extract(epoch FROM coalesce(e.resolved_at, now()) - e.started_at)) AS avg_duration
            FROM alert_events e JOIN alert_rules r ON r.id = e.rule_id
            WHERE e.organization_id = ? AND e.started_at >= ? AND e.started_at < ?
            GROUP BY r.id, r.name, r.severity
            ORDER BY fired DESC
            LIMIT 10
            """;
}
