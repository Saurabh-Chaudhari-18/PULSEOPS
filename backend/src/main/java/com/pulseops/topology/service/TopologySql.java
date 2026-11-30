package com.pulseops.topology.service;

/**
 * Dependency map queries over spans (ADR-033). A CLIENT or PRODUCER span whose child SERVER or
 * CONSUMER span belongs to another service is a call between services; a database CLIENT span
 * is a database call; any other outgoing span went somewhere PulseOps does not monitor.
 * Every query filters by organization and time; parameters: org, from, to.
 */
final class TopologySql {

    private TopologySql() {
    }

    private static final String MEASURES = """
                   count(*) AS calls,
                   count(*) FILTER (WHERE c.status_code = 'ERROR') AS errors,
                   percentile_cont(0.95) WITHIN GROUP (ORDER BY c.duration_ms) AS p95_ms,
                   avg(c.duration_ms) AS avg_ms
            """;

    private static final String IS_DATABASE =
            "(jsonb_exists(c.attributes, 'db.system') OR jsonb_exists(c.attributes, 'db.system.name'))";

    static final String SERVICE_EDGES = """
            SELECT c.service_id AS source_id, s.service_id AS target_id,
            """ + MEASURES + """
            FROM distributed_traces c
            JOIN distributed_traces s
              ON s.organization_id = c.organization_id AND s.trace_id = c.trace_id
             AND s.parent_span_id = c.span_id AND s.kind IN ('SERVER', 'CONSUMER')
             AND s.service_id <> c.service_id
            WHERE c.organization_id = ? AND c.kind IN ('CLIENT', 'PRODUCER')
              AND c.start_time >= ? AND c.start_time < ?
            GROUP BY c.service_id, s.service_id
            """;

    static final String DATABASE_EDGES = """
            SELECT c.service_id AS source_id,
                   left(coalesce(c.attributes ->> 'db.system.name', c.attributes ->> 'db.system'), 60) AS db_system,
                   left(nullif(coalesce(c.attributes ->> 'db.namespace', c.attributes ->> 'db.name'), ''), 120) AS db_name,
            """ + MEASURES + """
            FROM distributed_traces c
            WHERE c.organization_id = ? AND c.kind = 'CLIENT' AND c.start_time >= ? AND c.start_time < ?
              AND\s""" + IS_DATABASE + """

            GROUP BY 1, 2, 3
            ORDER BY calls DESC
            LIMIT 200
            """;

    /**
     * Outgoing calls with no monitored receiver: named by peer.service, queue, host, or span name.
     * The URL host is cut out without a literal question mark ({@code chr(63)}), which a JDBC
     * driver could mistake for a parameter.
     */
    static final String EXTERNAL_EDGES = """
            SELECT c.service_id AS source_id,
                   CASE WHEN c.kind = 'PRODUCER' THEN 'messaging' ELSE 'external' END AS target_type,
                   left(coalesce(
                       nullif(c.attributes ->> 'peer.service', ''),
                       CASE WHEN c.kind = 'PRODUCER' THEN nullif(coalesce(c.attributes ->> 'messaging.destination.name',
                                                                          c.attributes ->> 'messaging.destination'), '') END,
                       nullif(c.attributes ->> 'server.address', ''),
                       nullif(c.attributes ->> 'net.peer.name', ''),
                       nullif(split_part(split_part(split_part(split_part(
                           regexp_replace(coalesce(c.attributes ->> 'url.full', c.attributes ->> 'http.url'),
                                          '^[A-Za-z][A-Za-z0-9+.-]*://([^@/#]*@){0,1}', ''),
                           '/', 1), ':', 1), chr(63), 1), '#', 1), ''),
                       c.name), 200) AS target,
            """ + MEASURES + """
            FROM distributed_traces c
            WHERE c.organization_id = ? AND c.kind IN ('CLIENT', 'PRODUCER')
              AND c.start_time >= ? AND c.start_time < ?
              AND NOT\s""" + IS_DATABASE + """

              AND NOT EXISTS (SELECT 1 FROM distributed_traces s
                              WHERE s.organization_id = c.organization_id AND s.trace_id = c.trace_id
                                AND s.parent_span_id = c.span_id AND s.kind IN ('SERVER', 'CONSUMER'))
            GROUP BY 1, 2, 3
            ORDER BY calls DESC
            LIMIT 200
            """;

    /** org: live services with their projects. */
    static final String SERVICES = """
            SELECT s.id, s.name, s.project_id, p.name AS project_name
            FROM services s
            JOIN projects p ON p.id = s.project_id AND p.organization_id = s.organization_id
            WHERE s.organization_id = ? AND s.deleted_at IS NULL AND p.deleted_at IS NULL
            ORDER BY lower(s.name)
            """;
}
