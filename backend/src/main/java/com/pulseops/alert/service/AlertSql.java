package com.pulseops.alert.service;

/** SQL of alert rules, channels, history and delivery. All statements run under tenant RLS. */
final class AlertSql {

    private AlertSql() {
    }

    // ------------------------------------------------------------------------------- rules

    private static final String RULE_VIEW = """
            SELECT r.id, r.name, r.description, r.metric, r.operator, r.threshold, r.window_seconds, r.severity,
                   r.enabled, r.min_requests, r.notify_on_resolve, r.project_id, p.name AS project_name,
                   r.service_id, s.name AS service_name, r.last_evaluated_at, r.created_at, r.updated_at,
                   r.slo_id, sl.name AS slo_name,
                   (SELECT count(*) FROM alert_events e WHERE e.rule_id = r.id AND e.state = 'firing') AS firing,
                   (SELECT coalesce(json_agg(json_build_object('id', c.id, 'name', c.name, 'type', c.type)
                                             ORDER BY c.name), '[]'::json)
                      FROM alert_rule_channels rc JOIN notification_channels c ON c.id = rc.channel_id
                     WHERE rc.rule_id = r.id)::text AS channels
            FROM alert_rules r
            LEFT JOIN projects p ON p.id = r.project_id
            LEFT JOIN services s ON s.id = r.service_id
            LEFT JOIN slos sl ON sl.id = r.slo_id
            WHERE r.organization_id = ?
            """;

    /** org. */
    static final String LIST_RULES = RULE_VIEW + " ORDER BY r.enabled DESC, lower(r.name)";

    /** org, rule. */
    static final String GET_RULE = RULE_VIEW + " AND r.id = ?";

    /** org, project, service, name, description, metric, operator, threshold, window, severity, enabled, min, resolve, user, slo. */
    static final String INSERT_RULE = """
            INSERT INTO alert_rules (organization_id, project_id, service_id, name, description, metric, operator,
                                     threshold, window_seconds, severity, enabled, min_requests, notify_on_resolve,
                                     created_by, slo_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """;

    /** project, service, name, description, metric, operator, threshold, window, severity, enabled, min, resolve, slo, id, org. */
    static final String UPDATE_RULE = """
            UPDATE alert_rules SET project_id = ?, service_id = ?, name = ?, description = ?, metric = ?, operator = ?,
                   threshold = ?, window_seconds = ?, severity = ?, enabled = ?, min_requests = ?, notify_on_resolve = ?,
                   slo_id = ?
            WHERE id = ? AND organization_id = ?
            """;

    /** org, rule. */
    static final String DELETE_RULE = "DELETE FROM alert_rules WHERE organization_id = ? AND id = ?";

    /** org, rule. */
    static final String UNLINK_CHANNELS = "DELETE FROM alert_rule_channels WHERE organization_id = ? AND rule_id = ?";

    /** org, rule, channel. */
    static final String LINK_CHANNEL = """
            INSERT INTO alert_rule_channels (organization_id, rule_id, channel_id) VALUES (?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    /** org, comma-separated channel ids. */
    static final String COUNT_CHANNELS = """
            SELECT count(*) FROM notification_channels
            WHERE organization_id = ? AND id::text = ANY (string_to_array(?, ','))
            """;

    /** org, project. */
    static final String PROJECT_EXISTS = """
            SELECT count(*) FROM projects WHERE organization_id = ? AND id = ? AND deleted_at IS NULL
            """;

    /** org, slo: the project and service an SLO is about. */
    static final String SLO_SCOPE = """
            SELECT o.project_id, o.service_id FROM slos o JOIN services s ON s.id = o.service_id
            WHERE o.organization_id = ? AND o.id = ? AND s.deleted_at IS NULL
            """;

    /** org, service: the service's project. */
    static final String SERVICE_PROJECT = """
            SELECT project_id FROM services WHERE organization_id = ? AND id = ? AND deleted_at IS NULL
            """;

    // ----------------------------------------------------------------------------- channels

    private static final String CHANNEL_VIEW = """
            SELECT c.id, c.name, c.type, c.target, c.enabled, c.last_delivery_at, c.last_delivery_status, c.created_at,
                   (SELECT count(*) FROM alert_rule_channels rc WHERE rc.channel_id = c.id) AS rules
            FROM notification_channels c
            WHERE c.organization_id = ?
            """;

    /** org. */
    static final String LIST_CHANNELS = CHANNEL_VIEW + " ORDER BY lower(c.name)";

    /** org, channel. */
    static final String GET_CHANNEL = CHANNEL_VIEW + " AND c.id = ?";

    /** org, name, type, target, enabled, user. */
    static final String INSERT_CHANNEL = """
            INSERT INTO notification_channels (organization_id, name, type, target, enabled, created_by)
            VALUES (?, ?, ?, ?, ?, ?)
            RETURNING id
            """;

    /** name, target, enabled, id, org. */
    static final String UPDATE_CHANNEL = """
            UPDATE notification_channels SET name = ?, target = ?, enabled = ? WHERE id = ? AND organization_id = ?
            """;

    /** org, channel. */
    static final String DELETE_CHANNEL = "DELETE FROM notification_channels WHERE organization_id = ? AND id = ?";

    /** status, id, org. */
    static final String CHANNEL_DELIVERY = """
            UPDATE notification_channels SET last_delivery_at = now(), last_delivery_status = ?
            WHERE id = ? AND organization_id = ?
            """;

    // ------------------------------------------------------------------------------ history

    /**
     * Alert events, newest first. org, states (comma list), rule ×2, service ×2, from, to,
     * cursor-time ×2, cursor-id, limit.
     */
    static final String LIST_EVENTS = """
            SELECT e.id, e.rule_id, r.name AS rule_name, r.metric, e.service_id, s.name AS service_name,
                   e.incident_id, i.title AS incident_title, e.state, e.severity, e.observed_value, e.threshold,
                   e.message, e.started_at, e.last_value_at, e.resolved_at
            FROM alert_events e
            JOIN alert_rules r ON r.id = e.rule_id
            LEFT JOIN services s ON s.id = e.service_id
            LEFT JOIN incidents i ON i.id = e.incident_id
            WHERE e.organization_id = ?
              AND e.state = ANY (string_to_array(?, ','))
              AND (?::uuid IS NULL OR e.rule_id = ?)
              AND (?::uuid IS NULL OR e.service_id = ?)
              AND e.started_at < ? AND coalesce(e.resolved_at, 'infinity') >= ?
              AND (?::timestamptz IS NULL OR (e.started_at, e.id) < (?, ?::uuid))
            ORDER BY e.started_at DESC, e.id DESC
            LIMIT ?
            """;

    /** org, comma-separated event ids. */
    static final String EVENT_NOTIFICATIONS = """
            SELECT n.id, n.alert_event_id, n.channel_id, c.name AS channel_name, n.channel, n.destination, n.kind,
                   n.status, n.attempts, n.error_message, n.sent_at, n.created_at
            FROM alert_notifications n
            LEFT JOIN notification_channels c ON c.id = n.channel_id
            WHERE n.organization_id = ? AND n.alert_event_id::text = ANY (string_to_array(?, ','))
            ORDER BY n.created_at
            """;

    // ---------------------------------------------------------------------------- evaluator

    /** Requires app.discovery = 'on'. */
    static final String DISCOVER_ORGS = "SELECT DISTINCT organization_id FROM alert_rules WHERE enabled";

    /** org. */
    static final String ENABLED_RULES = """
            SELECT id, name, metric, operator, threshold, window_seconds, severity, min_requests, notify_on_resolve,
                   project_id, service_id, slo_id, coalesce(last_evaluated_at, created_at) AS since
            FROM alert_rules
            WHERE organization_id = ? AND enabled
            ORDER BY id
            """;

    /** org, project ×2, service ×2: active services a rule covers, with their telemetry history. */
    static final String SCOPE_SERVICES = """
            SELECT s.id, s.name, ic.first_telemetry_at, ic.last_telemetry_at, coalesce(ic.status, 'not_connected') AS status
            FROM services s
            LEFT JOIN integration_connections ic ON ic.service_id = s.id
            WHERE s.organization_id = ? AND s.deleted_at IS NULL AND s.status = 'active'
              AND (?::uuid IS NULL OR s.project_id = ?)
              AND (?::uuid IS NULL OR s.id = ?)
            ORDER BY s.name
            LIMIT 200
            """;

    /** rule, service, incident. */
    static final String FIRING = """
            SELECT id FROM alert_events
            WHERE rule_id = ? AND service_id IS NOT DISTINCT FROM ? AND incident_id IS NOT DISTINCT FROM ?
              AND state = 'firing'
            """;

    /** org, rule, service, incident, severity, value, threshold, message, started. */
    static final String OPEN_EVENT = """
            INSERT INTO alert_events (organization_id, rule_id, service_id, incident_id, state, severity, observed_value,
                                      threshold, message, started_at, last_value_at)
            VALUES (?, ?, ?, ?, 'firing', ?, ?, ?, ?, ?, now())
            ON CONFLICT (rule_id, service_id, incident_id) WHERE state = 'firing' DO NOTHING
            RETURNING id
            """;

    /** value, message, id. */
    static final String UPDATE_VALUE = """
            UPDATE alert_events SET observed_value = ?, message = ?, last_value_at = now() WHERE id = ? AND state = 'firing'
            """;

    /** value, id. */
    static final String RESOLVE_EVENT = """
            UPDATE alert_events SET state = 'resolved', resolved_at = now(), observed_value = coalesce(?, observed_value)
            WHERE id = ? AND state = 'firing'
            """;

    /** rule: firing incident alerts whose incident is over. */
    static final String ENDED_INCIDENT_EVENTS = """
            SELECT e.id FROM alert_events e JOIN incidents i ON i.id = e.incident_id
            WHERE e.rule_id = ? AND e.state = 'firing' AND i.status IN ('resolved', 'closed')
            """;

    /** rule: firing events of services the rule no longer covers (or that were removed). */
    static final String EVENTS_OF_SERVICES = """
            SELECT id, service_id FROM alert_events WHERE rule_id = ? AND state = 'firing' AND service_id IS NOT NULL
            """;

    /** org, since, min-rank, project ×2, service ×2. */
    static final String NEW_INCIDENTS = """
            SELECT i.id, i.title, i.severity, i.service_id, s.name AS service_name
            FROM incidents i
            LEFT JOIN services s ON s.id = i.service_id
            WHERE i.organization_id = ? AND i.detected_at > ?
              AND (CASE i.severity WHEN 'critical' THEN 4 WHEN 'high' THEN 3 WHEN 'medium' THEN 2 ELSE 1 END) >= ?
              AND i.status NOT IN ('resolved', 'closed')
              AND (?::uuid IS NULL OR i.project_id = ?)
              AND (?::uuid IS NULL OR i.service_id = ?)
            ORDER BY i.detected_at
            LIMIT 50
            """;

    /** org, rule. */
    static final String RULE_CHANNELS = """
            SELECT c.id, c.type, c.target FROM alert_rule_channels rc JOIN notification_channels c ON c.id = rc.channel_id
            WHERE rc.organization_id = ? AND rc.rule_id = ? AND c.enabled
            """;

    /** org, rule, event, incident, channel-id, channel-type, destination, kind, payload. */
    static final String INSERT_NOTIFICATION = """
            INSERT INTO alert_notifications (organization_id, rule_id, alert_event_id, incident_id, channel_id, channel,
                                             destination, kind, payload)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            RETURNING id
            """;

    /** id, org. */
    static final String MARK_EVALUATED = "UPDATE alert_rules SET last_evaluated_at = now() WHERE id = ? AND organization_id = ?";

    /** org, max-attempts. */
    static final String PENDING = """
            SELECT n.id, n.channel_id, n.kind, n.payload::text AS payload, c.type, c.target
            FROM alert_notifications n
            JOIN notification_channels c ON c.id = n.channel_id
            WHERE n.organization_id = ? AND n.status <> 'sent' AND n.attempts < ? AND c.enabled
              AND n.created_at > now() - interval '24 hours'
            ORDER BY n.created_at
            LIMIT 100
            """;

    /** status, error, status, id, org. */
    static final String MARK_DELIVERY = """
            UPDATE alert_notifications
            SET status = ?, error_message = ?, attempts = attempts + 1,
                sent_at = CASE WHEN ? = 'sent' THEN now() ELSE sent_at END
            WHERE id = ? AND organization_id = ?
            """;

    /** org, limit: latest deliveries. */
    static final String RECENT_NOTIFICATIONS = """
            SELECT n.id, n.alert_event_id, n.channel_id, c.name AS channel_name, n.channel, n.destination, n.kind,
                   n.status, n.attempts, n.error_message, n.sent_at, n.created_at
            FROM alert_notifications n
            LEFT JOIN notification_channels c ON c.id = n.channel_id
            WHERE n.organization_id = ?
            ORDER BY n.created_at DESC
            LIMIT ?
            """;
}
