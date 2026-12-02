package com.pulseops.alert.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.alert.service.AlertMetrics.Metric;
import com.pulseops.audit.service.AuditService;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.explore.service.Cursor;
import com.pulseops.monitoring.service.TimeWindow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Alert rules, notification channels, alert history and delivery (ADR-028). */
@Service
public class AlertService {

    static final String NO_CONTROL = "^[^\\p{Cntrl}]+$";

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);
    public static final int MAX_LIMIT = 200;
    static final List<String> SEVERITIES = List.of("critical", "high", "medium", "low");
    static final List<String> CHANNEL_TYPES = List.of("email", "webhook", "slack");

    public record ChannelRef(UUID id, String name, String type) {
    }

    public record RuleView(UUID id, String name, String description, String metric, String metricLabel, String unit,
                           String operator, Double threshold, int windowSeconds, String severity, boolean enabled,
                           int minRequests, boolean notifyOnResolve, UUID projectId, String projectName, UUID serviceId,
                           String serviceName, long firing, List<ChannelRef> channels, Instant lastEvaluatedAt,
                           Instant createdAt, Instant updatedAt, UUID sloId, String sloName) {
    }

    public record RuleRequest(@NotBlank @Size(min = 2, max = 160) @Pattern(regexp = NO_CONTROL, message = "must not contain control characters")
                                String name, @Size(max = 1000) String description,
                              @NotBlank String metric, String operator, Double threshold, Integer windowSeconds,
                              @NotBlank String severity, Boolean enabled, Integer minRequests, Boolean notifyOnResolve,
                              UUID projectId, UUID serviceId, List<UUID> channelIds, UUID sloId) {
    }

    public record ChannelView(UUID id, String name, String type, String target, boolean enabled,
                              Instant lastDeliveryAt, String lastDeliveryStatus, long rules, Instant createdAt) {
    }

    public record ChannelRequest(@Size(min = 2, max = 120) @Pattern(regexp = NO_CONTROL, message = "must not contain control characters")
                                String name, String type, @Size(max = 2000) String target,
                                 Boolean enabled) {
    }

    public record NotificationView(UUID id, UUID alertEventId, UUID channelId, String channelName, String channelType,
                                   String destination, String kind, String status, int attempts, String error,
                                   Instant sentAt, Instant createdAt) {
    }

    public record EventView(UUID id, UUID ruleId, String ruleName, String metric, UUID serviceId, String serviceName,
                            UUID incidentId, String incidentTitle, String state, String severity, Double observedValue,
                            Double threshold, String message, Instant startedAt, Instant lastValueAt,
                            Instant resolvedAt, List<NotificationView> notifications) {
    }

    public record EventPage(Instant from, Instant to, List<EventView> events, String nextCursor) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final AuditService audit;
    private final Notifiers notifiers;
    private final PulseOpsProperties.Alerts settings;

    public AlertService(JdbcTemplate jdbc, ObjectMapper objectMapper, AuditService audit, Notifiers notifiers,
                        PulseOpsProperties props) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.audit = audit;
        this.notifiers = notifiers;
        this.settings = props.alerts();
    }

    // ------------------------------------------------------------------------------- rules

    @Transactional(readOnly = true)
    public List<RuleView> rules(OrgAccess access) {
        return jdbc.query(AlertSql.LIST_RULES, (rs, n) -> rule(rs), access.organizationId());
    }

    @Transactional(readOnly = true)
    public RuleView rule(OrgAccess access, UUID id) {
        List<RuleView> rows = jdbc.query(AlertSql.GET_RULE, (rs, n) -> rule(rs), access.organizationId(), id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("RULE_NOT_FOUND", "No such alert rule");
        }
        return rows.get(0);
    }

    @Transactional
    public RuleView createRule(OrgAccess access, RuleRequest request) {
        Validated v = validate(access, request);
        UUID id = jdbc.queryForObject(AlertSql.INSERT_RULE, UUID.class, access.organizationId(), v.projectId, v.serviceId,
                request.name().trim(), blank(request.description()), v.metric.code, v.operator, v.threshold, v.window,
                v.severity, request.enabled() == null || request.enabled(), v.minRequests,
                request.notifyOnResolve() == null || request.notifyOnResolve(), access.userId(), v.sloId);
        link(access, id, v.channels);
        audit.record(access.userId(), "alert_rule.created", "alert_rule", id, Map.of("metric", v.metric.code));
        return rule(access, id);
    }

    @Transactional
    public RuleView updateRule(OrgAccess access, UUID id, RuleRequest request) {
        rule(access, id);
        Validated v = validate(access, request);
        jdbc.update(AlertSql.UPDATE_RULE, v.projectId, v.serviceId, request.name().trim(), blank(request.description()),
                v.metric.code, v.operator, v.threshold, v.window, v.severity, request.enabled() == null || request.enabled(),
                v.minRequests, request.notifyOnResolve() == null || request.notifyOnResolve(), v.sloId, id,
                access.organizationId());
        jdbc.update(AlertSql.UNLINK_CHANNELS, access.organizationId(), id);
        link(access, id, v.channels);
        audit.record(access.userId(), "alert_rule.updated", "alert_rule", id, Map.of("metric", v.metric.code));
        return rule(access, id);
    }

    @Transactional
    public void deleteRule(OrgAccess access, UUID id) {
        if (jdbc.update(AlertSql.DELETE_RULE, access.organizationId(), id) == 0) {
            throw ApiException.notFound("RULE_NOT_FOUND", "No such alert rule");
        }
        audit.record(access.userId(), "alert_rule.deleted", "alert_rule", id, Map.of());
    }

    private record Validated(Metric metric, String operator, double threshold, int window, String severity,
                             int minRequests, UUID projectId, UUID serviceId, List<UUID> channels, UUID sloId) {
    }

    private Validated validate(OrgAccess access, RuleRequest r) {
        Metric metric = Metric.of(r.metric());
        String operator = r.operator() == null ? null : r.operator().trim().toLowerCase(Locale.ROOT);
        AlertMetrics.validate(metric, operator, r.threshold());
        if (!metric.hasThreshold()) {
            operator = "gte";
        }
        double threshold = metric.hasThreshold() ? r.threshold() : 0;
        int window = r.windowSeconds() == null ? 300 : r.windowSeconds();
        if (window < 60 || window > 86_400 || window % 60 != 0) {
            throw ApiException.badRequest("INVALID_WINDOW", "windowSeconds must be whole minutes between 60 and 86400");
        }
        String severity = r.severity().trim().toLowerCase(Locale.ROOT);
        if (!SEVERITIES.contains(severity)) {
            throw ApiException.badRequest("INVALID_SEVERITY", "severity must be critical, high, medium or low");
        }
        int minRequests = r.minRequests() == null ? 20 : r.minRequests();
        if (minRequests < 0 || minRequests > 1_000_000) {
            throw ApiException.badRequest("INVALID_MIN_REQUESTS", "minRequests must be between 0 and 1000000");
        }
        UUID org = access.organizationId();
        UUID projectId = r.projectId();
        UUID serviceId = r.serviceId();
        UUID sloId = null;
        if (metric == Metric.SLO_BURN_RATE) {
            // The SLO decides the service; a burn-rate rule has no scope of its own.
            if (r.sloId() == null) {
                throw ApiException.badRequest("SLO_REQUIRED", "A burn-rate rule needs the SLO it watches (sloId)");
            }
            List<Map<String, Object>> slo = jdbc.queryForList(AlertSql.SLO_SCOPE, org, r.sloId());
            if (slo.isEmpty()) {
                throw ApiException.notFound("SLO_NOT_FOUND", "No such SLO");
            }
            sloId = r.sloId();
            projectId = (UUID) slo.get(0).get("project_id");
            serviceId = (UUID) slo.get(0).get("service_id");
        } else if (r.sloId() != null) {
            throw ApiException.badRequest("INVALID_METRIC", "Only slo_burn_rate rules watch an SLO");
        } else if (serviceId != null) {
            List<UUID> p = jdbc.queryForList(AlertSql.SERVICE_PROJECT, UUID.class, org, r.serviceId());
            if (p.isEmpty()) {
                throw ApiException.notFound("SERVICE_NOT_FOUND", "No such service");
            }
            if (projectId != null && !projectId.equals(p.get(0))) {
                throw ApiException.badRequest("SERVICE_NOT_IN_PROJECT", "The service does not belong to this project");
            }
            projectId = p.get(0);
        } else if (projectId != null && count(AlertSql.PROJECT_EXISTS, org, projectId) == 0) {
            throw ApiException.notFound("PROJECT_NOT_FOUND", "No such project");
        }
        List<UUID> channels = r.channelIds() == null ? List.of() : List.copyOf(new LinkedHashSet<>(r.channelIds()));
        if (!channels.isEmpty() && count(AlertSql.COUNT_CHANNELS, org, csv(channels)) != channels.size()) {
            throw ApiException.badRequest("CHANNEL_NOT_FOUND", "Every channel must belong to this organization");
        }
        return new Validated(metric, operator, threshold, window, severity, minRequests, projectId, serviceId, channels,
                sloId);
    }

    private void link(OrgAccess access, UUID ruleId, List<UUID> channels) {
        for (UUID c : channels) {
            jdbc.update(AlertSql.LINK_CHANNEL, access.organizationId(), ruleId, c);
        }
    }

    private RuleView rule(ResultSet rs) throws SQLException {
        Metric m = Metric.of(rs.getString("metric"));
        List<Map<String, Object>> refs = parseList(rs.getString("channels"));
        List<ChannelRef> channels = refs.stream().map(c -> new ChannelRef(UUID.fromString(c.get("id").toString()),
                Objects.toString(c.get("name")), Objects.toString(c.get("type")))).toList();
        return new RuleView(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("description"), m.code,
                m.label, m.unit, m.hasThreshold() ? rs.getString("operator") : null,
                m.hasThreshold() ? rs.getDouble("threshold") : null, rs.getInt("window_seconds"), rs.getString("severity"),
                rs.getBoolean("enabled"), rs.getInt("min_requests"), rs.getBoolean("notify_on_resolve"),
                rs.getObject("project_id", UUID.class), rs.getString("project_name"), rs.getObject("service_id", UUID.class),
                rs.getString("service_name"), rs.getLong("firing"), channels, instant(rs, "last_evaluated_at"),
                instant(rs, "created_at"), instant(rs, "updated_at"), rs.getObject("slo_id", UUID.class),
                rs.getString("slo_name"));
    }

    // ----------------------------------------------------------------------------- channels

    @Transactional(readOnly = true)
    public List<ChannelView> channels(OrgAccess access) {
        return jdbc.query(AlertSql.LIST_CHANNELS, (rs, n) -> channel(rs), access.organizationId());
    }

    @Transactional(readOnly = true)
    public ChannelView channel(OrgAccess access, UUID id) {
        List<ChannelView> rows = jdbc.query(AlertSql.GET_CHANNEL, (rs, n) -> channel(rs), access.organizationId(), id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("CHANNEL_NOT_FOUND", "No such notification channel");
        }
        return rows.get(0);
    }

    @Transactional
    public ChannelView createChannel(OrgAccess access, ChannelRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw ApiException.badRequest("INVALID_NAME", "Give the channel a name");
        }
        String type = request.type() == null ? "" : request.type().trim().toLowerCase(Locale.ROOT);
        if (!CHANNEL_TYPES.contains(type)) {
            throw ApiException.badRequest("INVALID_TYPE", "type must be email, webhook or slack");
        }
        String target = target(type, request.target());
        try {
            UUID id = jdbc.queryForObject(AlertSql.INSERT_CHANNEL, UUID.class, access.organizationId(), request.name().trim(),
                    type, target, request.enabled() == null || request.enabled(), access.userId());
            audit.record(access.userId(), "notification_channel.created", "notification_channel", id, Map.of("type", type));
            return channel(access, id);
        } catch (DuplicateKeyException e) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "CHANNEL_NAME_TAKEN",
                    "A channel with this name already exists");
        }
    }

    @Transactional
    public ChannelView updateChannel(OrgAccess access, UUID id, ChannelRequest request) {
        record Current(String name, String type, String target, boolean enabled) {
        }
        List<Current> rows = jdbc.query("SELECT name, type, target, enabled FROM notification_channels WHERE organization_id = ? AND id = ?",
                (rs, n) -> new Current(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)),
                access.organizationId(), id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("CHANNEL_NOT_FOUND", "No such notification channel");
        }
        Current c = rows.get(0);
        String name = request.name() == null ? c.name() : request.name().trim();
        String target = request.target() == null || request.target().isBlank() ? c.target() : target(c.type(), request.target());
        boolean enabled = request.enabled() == null ? c.enabled() : request.enabled();
        try {
            jdbc.update(AlertSql.UPDATE_CHANNEL, name, target, enabled, id, access.organizationId());
        } catch (DuplicateKeyException e) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "CHANNEL_NAME_TAKEN",
                    "A channel with this name already exists");
        }
        audit.record(access.userId(), "notification_channel.updated", "notification_channel", id,
                Map.of("targetChanged", !target.equals(c.target()), "enabled", enabled));
        return channel(access, id);
    }

    @Transactional
    public void deleteChannel(OrgAccess access, UUID id) {
        if (jdbc.update(AlertSql.DELETE_CHANNEL, access.organizationId(), id) == 0) {
            throw ApiException.notFound("CHANNEL_NOT_FOUND", "No such notification channel");
        }
        audit.record(access.userId(), "notification_channel.deleted", "notification_channel", id, Map.of());
    }

    /** Sends a test message now and reports the outcome; the attempt is recorded like any delivery. */
    public NotificationView testChannel(OrgAccess access, UUID id) {
        String organizationName = jdbc.queryForList("SELECT name FROM organizations WHERE id = ?", String.class,
                access.organizationId()).stream().findFirst().orElse("your organization");
        record Target(String type, String target) {
        }
        List<Target> rows = jdbc.query("SELECT type, target FROM notification_channels WHERE organization_id = ? AND id = ?",
                (rs, n) -> new Target(rs.getString(1), rs.getString(2)), access.organizationId(), id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("CHANNEL_NOT_FOUND", "No such notification channel");
        }
        Target t = rows.get(0);
        Map<String, Object> payload = new LinkedHashMap<>();
        String subject = "[PulseOps] Test notification";
        String text = "This is a test notification from PulseOps for " + organizationName
                + ". If you can read it, the channel works.";
        payload.put("type", "alert.test");
        payload.put("subject", subject);
        payload.put("text", text);
        payload.put("organization", organizationName);
        payload.put("sentAt", Instant.now().toString());
        UUID nid = jdbc.queryForObject(AlertSql.INSERT_NOTIFICATION, UUID.class, access.organizationId(), null, null, null,
                id, t.type(), display(t.type(), t.target()), "test", json(payload));
        deliver(access.organizationId(), nid, id, t.type(), t.target(), new Notifiers.Message("test", subject, text, payload));
        audit.record(access.userId(), "notification_channel.tested", "notification_channel", id, Map.of());
        return jdbc.query(AlertSql.RECENT_NOTIFICATIONS, (rs, n) -> notification(rs), access.organizationId(), 20).stream()
                .filter(n -> n.id().equals(nid)).findFirst().orElseThrow();
    }

    private String target(String type, String raw) {
        if ("email".equals(type)) {
            return WebhookTargets.validateEmail(raw);
        }
        return WebhookTargets.validateUrl(raw, settings.allowHttpWebhooks()).toString();
    }

    static String display(String type, String target) {
        return "email".equals(type) ? target : WebhookTargets.mask(target);
    }

    private ChannelView channel(ResultSet rs) throws SQLException {
        String type = rs.getString("type");
        return new ChannelView(rs.getObject("id", UUID.class), rs.getString("name"), type,
                display(type, rs.getString("target")), rs.getBoolean("enabled"), instant(rs, "last_delivery_at"),
                rs.getString("last_delivery_status"), rs.getLong("rules"), instant(rs, "created_at"));
    }

    // ------------------------------------------------------------------------------ history

    @Transactional(readOnly = true)
    public EventPage events(OrgAccess access, TimeWindow window, String state, UUID ruleId, UUID serviceId,
                            String cursorToken, Integer limit) {
        String states = switch (state == null || state.isBlank() ? "all" : state.trim().toLowerCase(Locale.ROOT)) {
            case "firing" -> "firing";
            case "resolved" -> "resolved";
            case "all" -> "firing,resolved";
            default -> throw ApiException.badRequest("INVALID_STATE", "state must be firing, resolved or all");
        };
        Cursor cursor = Cursor.decode(cursorToken);
        Timestamp cursorTime = cursor == null ? null : Timestamp.from(cursor.time());
        UUID cursorId = null;
        if (cursor != null) {
            try {
                cursorId = UUID.fromString(cursor.id());
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("INVALID_CURSOR", "The page cursor is not valid; start from the first page");
            }
        }
        int size = limit == null ? 50 : Math.max(1, Math.min(limit, MAX_LIMIT));
        List<EventView> rows = new ArrayList<>(jdbc.query(AlertSql.LIST_EVENTS, (rs, n) -> event(rs, List.of()),
                access.organizationId(), states, ruleId, ruleId, serviceId, serviceId, Timestamp.from(window.to()),
                Timestamp.from(window.from()), cursorTime, cursorTime, cursorId, size + 1));
        String next = null;
        if (rows.size() > size) {
            rows = new ArrayList<>(rows.subList(0, size));
            EventView last = rows.get(size - 1);
            next = new Cursor(last.startedAt(), last.id().toString()).encode();
        }
        if (!rows.isEmpty()) {
            Map<UUID, List<NotificationView>> byEvent = jdbc.query(AlertSql.EVENT_NOTIFICATIONS, (rs, n) -> notification(rs),
                    access.organizationId(), csv(rows.stream().map(EventView::id).toList())).stream()
                    .collect(Collectors.groupingBy(NotificationView::alertEventId, LinkedHashMap::new, Collectors.toList()));
            rows.replaceAll(e -> new EventView(e.id(), e.ruleId(), e.ruleName(), e.metric(), e.serviceId(), e.serviceName(),
                    e.incidentId(), e.incidentTitle(), e.state(), e.severity(), e.observedValue(), e.threshold(), e.message(),
                    e.startedAt(), e.lastValueAt(), e.resolvedAt(), byEvent.getOrDefault(e.id(), List.of())));
        }
        return new EventPage(window.from(), window.to(), List.copyOf(rows), next);
    }

    @Transactional(readOnly = true)
    public List<NotificationView> notifications(OrgAccess access, Integer limit) {
        int size = limit == null ? 50 : Math.max(1, Math.min(limit, MAX_LIMIT));
        return jdbc.query(AlertSql.RECENT_NOTIFICATIONS, (rs, n) -> notification(rs), access.organizationId(), size);
    }

    private static EventView event(ResultSet rs, List<NotificationView> notifications) throws SQLException {
        double observed = rs.getDouble("observed_value");
        Double observedValue = rs.wasNull() ? null : observed;
        double threshold = rs.getDouble("threshold");
        Double thresholdValue = rs.wasNull() ? null : threshold;
        return new EventView(rs.getObject("id", UUID.class), rs.getObject("rule_id", UUID.class), rs.getString("rule_name"),
                rs.getString("metric"), rs.getObject("service_id", UUID.class), rs.getString("service_name"),
                rs.getObject("incident_id", UUID.class), rs.getString("incident_title"), rs.getString("state"),
                rs.getString("severity"), observedValue, thresholdValue, rs.getString("message"),
                instant(rs, "started_at"), instant(rs, "last_value_at"), instant(rs, "resolved_at"), notifications);
    }

    private static NotificationView notification(ResultSet rs) throws SQLException {
        return new NotificationView(rs.getObject("id", UUID.class), rs.getObject("alert_event_id", UUID.class),
                rs.getObject("channel_id", UUID.class), rs.getString("channel_name"), rs.getString("channel"),
                rs.getString("destination"), rs.getString("kind"), rs.getString("status"), rs.getInt("attempts"),
                rs.getString("error_message"), instant(rs, "sent_at"), instant(rs, "created_at"));
    }

    // ----------------------------------------------------------------------------- delivery

    /** Sends pending (and retryable failed) notifications of the current organization. */
    public int deliverPending(UUID orgId) {
        record Pending(UUID id, UUID channelId, String kind, String payload, String type, String target) {
        }
        List<Pending> pending = jdbc.query(AlertSql.PENDING, (rs, n) -> new Pending(rs.getObject("id", UUID.class),
                rs.getObject("channel_id", UUID.class), rs.getString("kind"), rs.getString("payload"), rs.getString("type"),
                rs.getString("target")), orgId, settings.maxAttempts());
        int sent = 0;
        for (Pending p : pending) {
            Map<String, Object> payload = parseMap(p.payload());
            Notifiers.Message message = new Notifiers.Message(p.kind(), Objects.toString(payload.get("subject"), "[PulseOps] Alert"),
                    Objects.toString(payload.get("text"), ""), payload);
            if (deliver(orgId, p.id(), p.channelId(), p.type(), p.target(), message)) {
                sent++;
            }
        }
        return sent;
    }

    private boolean deliver(UUID orgId, UUID notificationId, UUID channelId, String type, String target,
                            Notifiers.Message message) {
        String status;
        String error = null;
        try {
            notifiers.send(type, target, message);
            status = "sent";
        } catch (Notifiers.DeliveryException e) {
            status = "failed";
            error = e.getMessage();
            log.info("Notification {} via {} failed: {}", notificationId, type, error);
        }
        jdbc.update(AlertSql.MARK_DELIVERY, status, error, status, notificationId, orgId);
        jdbc.update(AlertSql.CHANNEL_DELIVERY, status, channelId, orgId);
        return "sent".equals(status);
    }

    // ------------------------------------------------------------------------------ helpers

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    static String csv(List<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(Collectors.joining(","));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Map<String, Object>> parseList(String text) {
        try {
            return objectMapper.readValue(text == null ? "[]" : text, new TypeReference<List<Map<String, Object>>>() { });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private Map<String, Object> parseMap(String text) {
        try {
            return objectMapper.readValue(text == null ? "{}" : text, new TypeReference<Map<String, Object>>() { });
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }
}
