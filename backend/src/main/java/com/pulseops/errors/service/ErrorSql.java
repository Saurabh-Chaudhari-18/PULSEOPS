package com.pulseops.errors.service;

/** SQL of error issues. Every statement runs under tenant RLS. */
final class ErrorSql {

    private ErrorSql() {
    }

    /**
     * Adds a batch's occurrences of one issue. A resolved issue that happens again (after it was
     * resolved) is reopened as a regression; an ignored issue stays ignored. The sample is the
     * newest occurrence. org, project, service, fingerprint, kind, type, title, culprit, message,
     * stack, trace, count, first, last, version ×2. Returns the issue id.
     */
    static final String UPSERT_ISSUE = """
            INSERT INTO error_issues AS i (organization_id, project_id, service_id, fingerprint, kind, exception_type,
                                           title, culprit, sample_message, sample_stacktrace, sample_trace_id,
                                           occurrences, first_seen_at, last_seen_at, first_version, last_version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (service_id, fingerprint) DO UPDATE SET
                occurrences       = i.occurrences + EXCLUDED.occurrences,
                first_seen_at     = LEAST(i.first_seen_at, EXCLUDED.first_seen_at),
                last_seen_at      = GREATEST(i.last_seen_at, EXCLUDED.last_seen_at),
                last_version      = COALESCE(EXCLUDED.last_version, i.last_version),
                first_version     = COALESCE(i.first_version, EXCLUDED.first_version),
                title             = CASE WHEN EXCLUDED.last_seen_at >= i.last_seen_at THEN EXCLUDED.title ELSE i.title END,
                sample_message    = CASE WHEN EXCLUDED.last_seen_at >= i.last_seen_at THEN EXCLUDED.sample_message
                                         ELSE i.sample_message END,
                sample_stacktrace = CASE WHEN EXCLUDED.last_seen_at >= i.last_seen_at
                                         THEN COALESCE(EXCLUDED.sample_stacktrace, i.sample_stacktrace)
                                         ELSE i.sample_stacktrace END,
                sample_trace_id   = CASE WHEN EXCLUDED.last_seen_at >= i.last_seen_at
                                         THEN COALESCE(EXCLUDED.sample_trace_id, i.sample_trace_id)
                                         ELSE i.sample_trace_id END,
                status            = CASE WHEN i.status = 'resolved' AND EXCLUDED.last_seen_at > i.resolved_at
                                         THEN 'unresolved' ELSE i.status END,
                resolved_at       = CASE WHEN i.status = 'resolved' AND EXCLUDED.last_seen_at > i.resolved_at
                                         THEN NULL ELSE i.resolved_at END,
                regressed_at      = CASE WHEN i.status = 'resolved' AND EXCLUDED.last_seen_at > i.resolved_at
                                         THEN now() ELSE i.regressed_at END,
                regressions       = i.regressions + CASE WHEN i.status = 'resolved'
                                         AND EXCLUDED.last_seen_at > i.resolved_at THEN 1 ELSE 0 END
            RETURNING id
            """;

    /** org, issue, hour, count. */
    static final String ADD_COUNT = """
            INSERT INTO error_issue_counts AS c (organization_id, issue_id, bucket_start, occurrences)
            VALUES (?, ?, ?, ?)
            ON CONFLICT (issue_id, bucket_start) DO UPDATE SET occurrences = c.occurrences + EXCLUDED.occurrences
            """;

    private static final String ISSUE_COLUMNS = """
            i.id, i.service_id, s.name AS service_name, i.project_id, p.name AS project_name, i.kind, i.exception_type,
            i.title, i.culprit, i.status, i.occurrences, i.first_seen_at, i.last_seen_at, i.first_version,
            i.last_version, i.resolved_at, i.regressed_at, i.regressions, i.assignee_id, u.full_name AS assignee_name
            """;

    /**
     * Issues that happened in [from, to), with their count there. org, from, to, then filters:
     * service ×2, project ×2, statuses (comma list), query, pattern ×3, sort ×2, limit, offset.
     */
    static final String LIST = """
            WITH c AS (
                SELECT issue_id, sum(occurrences) AS n
                FROM error_issue_counts
                WHERE organization_id = ? AND bucket_start >= ? AND bucket_start < ?
                GROUP BY issue_id
            )
            SELECT \
            """ + ISSUE_COLUMNS + """
                   , c.n AS events, count(*) OVER () AS total
            FROM c
            JOIN error_issues i ON i.id = c.issue_id
            JOIN services s ON s.id = i.service_id AND s.deleted_at IS NULL
            JOIN projects p ON p.id = i.project_id
            LEFT JOIN users u ON u.id = i.assignee_id
            WHERE (?::uuid IS NULL OR i.service_id = ?)
              AND (?::uuid IS NULL OR i.project_id = ?)
              AND i.status = ANY (string_to_array(?, ','))
              AND (?::text IS NULL OR i.title ILIKE ? ESCAPE '\\' OR i.exception_type ILIKE ? ESCAPE '\\'
                   OR i.culprit ILIKE ? ESCAPE '\\')
            ORDER BY CASE ?::text WHEN 'events' THEN c.n END DESC NULLS LAST,
                     CASE ?::text WHEN 'first_seen' THEN i.first_seen_at END DESC NULLS LAST,
                     i.last_seen_at DESC, i.id
            LIMIT ? OFFSET ?
            """;

    /** Counts of issues seen in [from, to) by kind of news. org, from, to, from (new). */
    static final String SUMMARY = """
            WITH c AS (
                SELECT issue_id, sum(occurrences) AS n
                FROM error_issue_counts
                WHERE organization_id = ? AND bucket_start >= ? AND bucket_start < ?
                GROUP BY issue_id
            )
            SELECT count(*) FILTER (WHERE i.status = 'unresolved') AS unresolved,
                   count(*) FILTER (WHERE i.first_seen_at >= ?) AS new_issues,
                   count(*) FILTER (WHERE i.status = 'unresolved' AND i.regressed_at IS NOT NULL) AS regressed,
                   coalesce(sum(c.n), 0) AS events
            FROM c JOIN error_issues i ON i.id = c.issue_id
            JOIN services s ON s.id = i.service_id AND s.deleted_at IS NULL
            WHERE (?::uuid IS NULL OR i.service_id = ?)
              AND (?::uuid IS NULL OR i.project_id = ?)
            """;

    /** Per issue (comma list) and part of the range: org, from epoch, to epoch, parts, ids, from, to. */
    static final String TRENDS = """
            SELECT issue_id, width_bucket(extract(epoch FROM bucket_start)::float8, ?::float8, ?::float8, ?::int) AS part, sum(occurrences) AS n
            FROM error_issue_counts
            WHERE organization_id = ? AND issue_id::text = ANY (string_to_array(?, ','))
              AND bucket_start >= ? AND bucket_start < ?
            GROUP BY 1, 2
            """;

    /** org, issue. */
    static final String GET = "SELECT " + ISSUE_COLUMNS + """
                   , i.fingerprint, i.sample_message, i.sample_stacktrace, i.sample_trace_id, i.resolved_by,
                   rb.full_name AS resolved_by_name
            FROM error_issues i
            JOIN services s ON s.id = i.service_id
            JOIN projects p ON p.id = i.project_id
            LEFT JOIN users u ON u.id = i.assignee_id
            LEFT JOIN users rb ON rb.id = i.resolved_by
            WHERE i.organization_id = ? AND i.id = ?
            """;

    /** Hourly occurrences of one issue: org, issue, from, to. */
    static final String SERIES = """
            SELECT bucket_start, occurrences FROM error_issue_counts
            WHERE organization_id = ? AND issue_id = ? AND bucket_start >= ? AND bucket_start < ?
            ORDER BY bucket_start
            """;

    /** The newest raw occurrences still kept: org, service, fingerprint, limit. */
    static final String OCCURRENCES = """
            SELECT occurred_at, level, message, logger, trace_id, span_id
            FROM application_logs
            WHERE organization_id = ? AND service_id = ? AND fingerprint = ?
            ORDER BY occurred_at DESC
            LIMIT ?
            """;

    /** status, resolved_at, resolved_by, assignee, org, issue. */
    static final String UPDATE = """
            UPDATE error_issues SET status = ?, resolved_at = ?, resolved_by = ?, assignee_id = ?
            WHERE organization_id = ? AND id = ?
            """;

    static final String ACTIVE_MEMBER = """
            SELECT count(*) FROM organization_members WHERE organization_id = ? AND user_id = ? AND status = 'active'
            """;
}
