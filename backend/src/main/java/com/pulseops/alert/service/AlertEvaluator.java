package com.pulseops.alert.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import com.pulseops.alert.service.AlertMetrics.Metric;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.jobs.JobLeases;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.monitoring.service.ApiMonitoringService;
import com.pulseops.monitoring.service.DatabaseMonitoringService;
import com.pulseops.monitoring.service.DatabaseViews.DatabaseSummary;
import com.pulseops.monitoring.service.MonitoringViews.ServiceSummary;
import com.pulseops.monitoring.service.TimeWindow;
import com.pulseops.rca.service.SignalCollector;
import com.pulseops.slo.service.SloMath;
import com.pulseops.slo.service.SloMath.Counts;
import com.pulseops.slo.service.SloService;
import com.pulseops.slo.service.SloService.Definition;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Evaluates enabled alert rules every minute (ADR-028). A rule fires once per service (or per
 * incident) and stays firing — updating its value — until the condition clears; each transition
 * queues notifications to the rule's channels, which are then delivered with retries. Values
 * come from the same read models as the dashboards, over the rule's window ending at the last
 * complete minute.
 */
@Component
public class AlertEvaluator {

    private static final Logger log = LoggerFactory.getLogger(AlertEvaluator.class);
    static final Duration EXPORT_LAG = Duration.ofSeconds(60);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    public record Status(boolean enabled, Instant lastRunAt, Instant lastSuccessAt, String lastError, int rulesEvaluated,
                         int alertsOpened, int alertsResolved, int notificationsSent) {
        static final Status NEVER_RUN = new Status(true, null, null, null, 0, 0, 0, 0);
    }

    private record Rule(UUID id, String name, Metric metric, String operator, double threshold, int windowSeconds,
                        String severity, int minRequests, boolean notifyOnResolve, UUID projectId, UUID serviceId,
                        UUID sloId, Instant since) {
    }

    private record Target(UUID id, String name, Instant firstTelemetryAt, Instant lastTelemetryAt, String status) {
    }

    /** One measurement: {@code judged=false} means too little data to say either way. */
    record Outcome(boolean judged, Double value, boolean breached) {
        static final Outcome UNKNOWN = new Outcome(false, null, false);
    }

    private final JobLeases leases;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ApiMonitoringService api;
    private final DatabaseMonitoringService database;
    private final AlertService alerts;
    private final Clock clock;
    private final PulseOpsProperties props;
    private final SloService slos;
    /** Organizations whose evaluation failed in the latest run; null when the whole run failed. */
    private final AtomicReference<Set<UUID>> failedOrganizations = new AtomicReference<>(Set.of());
    private final AtomicReference<Status> status = new AtomicReference<>(Status.NEVER_RUN);

    public AlertEvaluator(JdbcTemplate jdbc, TransactionTemplate tx, ApiMonitoringService api,
                          DatabaseMonitoringService database, AlertService alerts, Clock clock, PulseOpsProperties props,
                          JobLeases leases, SloService slos) {
        this.slos = slos;
        this.leases = leases;
        this.jdbc = jdbc;
        this.tx = tx;
        this.api = api;
        this.database = database;
        this.alerts = alerts;
        this.clock = clock;
        this.props = props;
    }

    public Status status() {
        Status s = status.get();
        return new Status(props.alerts().evaluationEnabled(), s.lastRunAt(), s.lastSuccessAt(), s.lastError(),
                s.rulesEvaluated(), s.alertsOpened(), s.alertsResolved(), s.notificationsSent());
    }

    @Scheduled(initialDelayString = "${pulseops.alerts.evaluation-interval:60s}",
            fixedDelayString = "${pulseops.alerts.evaluation-interval:60s}")
    public void scheduledRun() {
        if (props.alerts().evaluationEnabled()) {
            leases.runExclusively("alert-evaluation", props.alerts().evaluationInterval(), () -> runOnce(clock.instant()));
        }
    }

    /** One evaluation pass over every organization with enabled rules. */
    public Status runOnce(Instant now) {
        Instant end = Instant.ofEpochSecond(Math.floorDiv(now.minus(EXPORT_LAG).getEpochSecond(), 60) * 60);
        int[] counts = new int[4];
        String error = null;
        Set<UUID> failed = new HashSet<>();
        boolean runFailed = false;
        try {
            List<UUID> orgs = tx.execute(s -> {
                jdbc.queryForObject("SELECT set_config('app.discovery', 'on', true)", String.class);
                return jdbc.queryForList(AlertSql.DISCOVER_ORGS, UUID.class);
            });
            for (UUID org : orgs == null ? List.<UUID>of() : orgs) {
                try {
                    TenantContext.callInOrganization(org, () -> {
                        evaluateOrganization(org, end, counts);
                        counts[3] += alerts.deliverPending(org);
                        return null;
                    });
                } catch (RuntimeException e) {
                    // One organization's problem must never stop alerting for the others.
                    failed.add(org);
                    log.error("Alert evaluation failed for organization {}", org, e);
                }
            }
            if (!failed.isEmpty()) {
                error = "Evaluation failed for " + failed.size() + " organization(s)";
            }
        } catch (RuntimeException e) {
            // Exception class only: messages can carry one tenant's data and this status is shared.
            error = "Evaluation run failed: " + e.getClass().getSimpleName();
            runFailed = true;
            log.warn("Alert evaluation failed", e);
        }
        Status previous = status.get();
        Status next = new Status(props.alerts().evaluationEnabled(), now, error == null ? now : previous.lastSuccessAt(),
                error, counts[0], counts[1], counts[2], counts[3]);
        status.set(next);
        failedOrganizations.set(runFailed ? null : Set.copyOf(failed));
        return next;
    }

    /**
     * What one organization may see: whether evaluation is on, when it ran, and whether the last
     * run had a problem that concerned it. Platform-wide counts are never included.
     */
    public Status statusFor(UUID organizationId) {
        Status s = status();
        Set<UUID> failed = failedOrganizations.get();
        boolean affected = failed == null || failed.contains(organizationId);
        return new Status(s.enabled(), s.lastRunAt(), affected ? s.lastSuccessAt() : s.lastRunAt(),
                affected && s.lastError() != null ? "The last run had a problem with your organization's data; the operator's logs have the details" : null, 0, 0, 0, 0);
    }

    void evaluateOrganization(UUID org, Instant end, int[] counts) {
        OrgAccess access = SignalCollector.systemAccess(org);
        List<Rule> rules = jdbc.query(AlertSql.ENABLED_RULES, (rs, n) -> new Rule(rs.getObject("id", UUID.class),
                rs.getString("name"), Metric.of(rs.getString("metric")), rs.getString("operator"), rs.getDouble("threshold"),
                rs.getInt("window_seconds"), rs.getString("severity"), rs.getInt("min_requests"),
                rs.getBoolean("notify_on_resolve"), rs.getObject("project_id", UUID.class),
                rs.getObject("service_id", UUID.class), rs.getObject("slo_id", UUID.class),
                rs.getTimestamp("since").toInstant()), org);
        Map<String, Object> cache = new HashMap<>();
        for (Rule rule : rules) {
            try {
                if (rule.metric() == Metric.INCIDENT_OPENED) {
                    evaluateIncidentRule(org, rule, counts);
                } else if (rule.metric() == Metric.SLO_BURN_RATE) {
                    evaluateSloRule(org, rule, end, counts);
                } else {
                    evaluateServiceRule(access, org, rule, end, cache, counts);
                }
                jdbc.update(AlertSql.MARK_EVALUATED, rule.id(), org);
                counts[0]++;
            } catch (RuntimeException e) {
                log.warn("Alert rule {} could not be evaluated: {}", rule.id(), e.toString());
            }
        }
    }

    private void evaluateServiceRule(OrgAccess access, UUID org, Rule rule, Instant end, Map<String, Object> cache,
                                     int[] counts) {
        Instant from = end.minusSeconds(rule.windowSeconds());
        List<Target> targets = jdbc.query(AlertSql.SCOPE_SERVICES, (rs, n) -> new Target(rs.getObject("id", UUID.class),
                rs.getString("name"), instant(rs.getTimestamp("first_telemetry_at")),
                instant(rs.getTimestamp("last_telemetry_at")), rs.getString("status")),
                org, rule.projectId(), rule.projectId(), rule.serviceId(), rule.serviceId());
        Set<UUID> covered = new HashSet<>();
        for (Target t : targets) {
            covered.add(t.id());
            Outcome o = measure(access, rule, t, from, end, cache);
            if (!o.judged()) {
                continue;
            }
            String message;
            if (!o.breached()) {
                message = AlertMetrics.describeRecovered(rule.metric(), o.value(), rule.operator(), rule.threshold(), t.name());
            } else if (rule.metric() == Metric.SERVICE_UNAVAILABLE) {
                message = "No requests reached " + t.name() + " in the last " + AlertMetrics.window(rule.windowSeconds());
            } else {
                message = AlertMetrics.describe(rule.metric(), o.value(), rule.operator(), rule.threshold(),
                        rule.windowSeconds(), t.name());
            }
            transition(org, rule, t.id(), t.name(), null, null, o.breached(), o.value(), message, counts);
        }
        // Services that left the rule's scope (archived, deleted, moved) stop firing quietly.
        jdbc.query(AlertSql.EVENTS_OF_SERVICES, rs -> {
            UUID service = rs.getObject("service_id", UUID.class);
            if (!covered.contains(service)) {
                jdbc.update(AlertSql.RESOLVE_EVENT, null, rs.getObject("id", UUID.class));
            }
        }, rule.id());
    }

    /**
     * A burn-rate rule fires when the SLO spends its budget at least {@code threshold} times too fast
     * over the rule's window <b>and</b> over a twelfth of it (multi-window alerting, SRE workbook):
     * the long window proves it matters, the short one that it is still happening, so the alert
     * resolves soon after the burning stops.
     */
    private void evaluateSloRule(UUID org, Rule rule, Instant end, int[] counts) {
        Optional<Definition> found = rule.sloId() == null ? Optional.empty() : slos.definition(org, rule.sloId());
        if (found.isEmpty()) {
            return;
        }
        Definition d = found.get();
        Counts longWindow = slos.counts(d, end.minusSeconds(rule.windowSeconds()), end);
        if (longWindow.valid() == 0 || longWindow.valid() < rule.minRequests()) {
            return;  // too little traffic to judge; the alert keeps its state
        }
        Counts shortWindow = slos.counts(d, end.minusSeconds(AlertMetrics.shortBurnWindow(rule.windowSeconds())), end);
        double longBurn = SloMath.burnRate(longWindow, d.targetPercent());
        Double shortBurn = SloMath.burnRate(shortWindow, d.targetPercent());
        boolean breached = AlertMetrics.breached(longBurn, rule.operator(), rule.threshold())
                && shortBurn != null && AlertMetrics.breached(shortBurn, rule.operator(), rule.threshold());
        List<String> names = jdbc.queryForList("SELECT name FROM services WHERE organization_id = ? AND id = ?",
                String.class, org, d.serviceId());
        String service = names.isEmpty() ? "its service" : names.get(0);
        String message = breached
                ? AlertMetrics.describeBurn(d.name(), longBurn, rule.operator(), rule.threshold(), rule.windowSeconds())
                : AlertMetrics.describeBurnRecovered(d.name(), longBurn, rule.operator(), rule.threshold());
        transition(org, rule, d.serviceId(), service, null, null, breached, longBurn, message + " on " + service, counts);
    }

    Outcome measure(OrgAccess access, Rule rule, Target t, Instant from, Instant to, Map<String, Object> cache) {
        if (rule.metric() == Metric.SERVICE_UNAVAILABLE) {
            if (t.firstTelemetryAt() == null || "disabled".equals(t.status())) {
                return Outcome.UNKNOWN;  // never sent data, or ingestion switched off on purpose
            }
            ServiceSummary s = cached(cache, "api|" + t.id() + "|" + from + "|" + to,
                    () -> api.summary(access, t.id(), window(from, to)));
            boolean silent = s != null && s.requests() == 0
                    && (t.lastTelemetryAt() == null || t.lastTelemetryAt().isBefore(from));
            return s == null ? Outcome.UNKNOWN : new Outcome(true, (double) s.requests(), silent);
        }
        if (rule.metric() == Metric.DB_DURATION) {
            DatabaseSummary d = cached(cache, "db|" + t.id() + "|" + from + "|" + to,
                    () -> database.summary(access, t.id(), window(from, to), null));
            if (d == null || d.calls() == 0 || d.calls() < rule.minRequests() || d.p95Ms() == null) {
                return Outcome.UNKNOWN;
            }
            return outcome(rule, d.p95Ms());
        }
        ServiceSummary s = cached(cache, "api|" + t.id() + "|" + from + "|" + to,
                () -> api.summary(access, t.id(), window(from, to)));
        if (s == null) {
            return Outcome.UNKNOWN;
        }
        if (rule.metric().needsTraffic && (s.requests() == 0 || s.requests() < rule.minRequests())) {
            return Outcome.UNKNOWN;
        }
        Double value = switch (rule.metric()) {
            case ERROR_RATE -> s.errorRate() == null ? null : s.errorRate() * 100;
            case AVAILABILITY -> s.errorRate() == null ? null : (1 - s.errorRate()) * 100;
            case P95_LATENCY -> s.p95Ms();
            case P99_LATENCY -> s.p99Ms();
            case AVG_LATENCY -> s.avgMs();
            case REQUEST_RATE -> s.requestsPerSecond() == null ? 0.0 : s.requestsPerSecond();
            default -> null;
        };
        return value == null ? Outcome.UNKNOWN : outcome(rule, value);
    }

    private static Outcome outcome(Rule rule, double value) {
        return new Outcome(true, value, AlertMetrics.breached(value, rule.operator(), rule.threshold()));
    }

    private void evaluateIncidentRule(UUID org, Rule rule, int[] counts) {
        int minRank = switch (rule.severity()) {
            case "critical" -> 4;
            case "high" -> 3;
            case "medium" -> 2;
            default -> 1;
        };
        record NewIncident(UUID id, String title, String severity, UUID serviceId, String serviceName) {
        }
        List<NewIncident> found = jdbc.query(AlertSql.NEW_INCIDENTS, (rs, n) -> new NewIncident(rs.getObject("id", UUID.class),
                rs.getString("title"), rs.getString("severity"), rs.getObject("service_id", UUID.class),
                rs.getString("service_name")), org, Timestamp.from(rule.since()), minRank, rule.projectId(),
                rule.projectId(), rule.serviceId(), rule.serviceId());
        for (NewIncident i : found) {
            transition(org, rule, i.serviceId(), i.serviceName(), i.id(), i.title(), true, null,
                    "Incident opened (" + i.severity() + "): " + i.title(), counts);
        }
        for (UUID eventId : jdbc.queryForList(AlertSql.ENDED_INCIDENT_EVENTS, UUID.class, rule.id())) {
            resolve(org, rule, eventId, null, "The incident was resolved", counts);
        }
    }

    /** Opens, updates or resolves the rule's alert for one service or incident. */
    private void transition(UUID org, Rule rule, UUID serviceId, String serviceName, UUID incidentId, String incidentTitle,
                            boolean breached, Double value, String message, int[] counts) {
        List<UUID> firing = jdbc.queryForList(AlertSql.FIRING, UUID.class, rule.id(), serviceId, incidentId);
        if (breached && firing.isEmpty()) {
            tx.executeWithoutResult(s -> {
                List<UUID> opened = jdbc.queryForList(AlertSql.OPEN_EVENT, UUID.class, org, rule.id(), serviceId, incidentId,
                        rule.severity(), value, rule.metric().hasThreshold() ? rule.threshold() : null, message,
                        Timestamp.from(clock.instant()));
                if (!opened.isEmpty()) {
                    counts[1]++;
                    queue(org, rule, opened.get(0), serviceId, serviceName, incidentId, incidentTitle, "firing", message,
                            value, clock.instant(), null);
                }
            });
        } else if (breached) {
            jdbc.update(AlertSql.UPDATE_VALUE, value, message, firing.get(0));
        } else if (!firing.isEmpty()) {
            resolve(org, rule, firing.get(0), value, message, counts);
        }
    }

    private void resolve(UUID org, Rule rule, UUID eventId, Double value, String message, int[] counts) {
        tx.executeWithoutResult(s -> {
            record Ev(UUID serviceId, String serviceName, UUID incidentId, String incidentTitle, Instant startedAt) {
            }
            List<Ev> ev = jdbc.query("""
                    SELECT e.service_id, sv.name AS service_name, e.incident_id, i.title AS incident_title, e.started_at
                    FROM alert_events e LEFT JOIN services sv ON sv.id = e.service_id
                    LEFT JOIN incidents i ON i.id = e.incident_id WHERE e.id = ?
                    """, (rs, n) -> new Ev(rs.getObject("service_id", UUID.class), rs.getString("service_name"),
                    rs.getObject("incident_id", UUID.class), rs.getString("incident_title"),
                    rs.getTimestamp("started_at").toInstant()), eventId);
            if (jdbc.update(AlertSql.RESOLVE_EVENT, value, eventId) == 1) {
                counts[2]++;
                if (rule.notifyOnResolve() && !ev.isEmpty()) {
                    Ev e = ev.get(0);
                    queue(org, rule, eventId, e.serviceId(), e.serviceName(), e.incidentId(), e.incidentTitle(), "resolved",
                            message, value, e.startedAt(), clock.instant());
                }
            }
        });
    }

    private void queue(UUID org, Rule rule, UUID eventId, UUID serviceId, String serviceName, UUID incidentId,
                       String incidentTitle, String kind, String message, Double value, Instant startedAt, Instant resolvedAt) {
        String where = incidentTitle != null ? incidentTitle : serviceName != null ? serviceName : "your services";
        String subject = "firing".equals(kind)
                ? "[PulseOps] " + rule.severity().toUpperCase() + ": " + rule.name() + " on " + where
                : "[PulseOps] Resolved: " + rule.name() + " on " + where;
        String url = props.publicUrl() + "/o/" + org + (incidentId != null ? "/incidents/" + incidentId
                : rule.sloId() != null ? "/slos/" + rule.sloId()
                : serviceId != null ? "/services/" + serviceId : "/alerts");
        StringBuilder text = new StringBuilder(message).append('\n');
        text.append("Started: ").append(TIME.format(startedAt)).append('\n');
        if (resolvedAt != null) {
            long minutes = Math.max(1, Duration.between(startedAt, resolvedAt).toMinutes());
            text.append("Resolved: ").append(TIME.format(resolvedAt)).append(" (after ").append(minutes).append(" min)\n");
        }
        text.append("Open in PulseOps: ").append(url);

        Map<String, Object> ruleInfo = new LinkedHashMap<>();
        ruleInfo.put("id", rule.id().toString());
        ruleInfo.put("name", rule.name());
        ruleInfo.put("metric", rule.metric().code);
        ruleInfo.put("operator", rule.metric().hasThreshold() ? rule.operator() : null);
        ruleInfo.put("threshold", rule.metric().hasThreshold() ? rule.threshold() : null);
        ruleInfo.put("windowSeconds", rule.windowSeconds());
        ruleInfo.put("severity", rule.severity());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "alert." + kind);
        payload.put("subject", subject);
        payload.put("text", text.toString());
        payload.put("rule", ruleInfo);
        if (serviceId != null) {
            payload.put("service", Map.of("id", serviceId.toString(), "name", serviceName == null ? "" : serviceName));
        }
        if (incidentId != null) {
            payload.put("incident", Map.of("id", incidentId.toString(), "title", incidentTitle == null ? "" : incidentTitle));
        }
        payload.put("value", value);
        payload.put("message", message);
        payload.put("startedAt", startedAt.toString());
        payload.put("resolvedAt", resolvedAt == null ? null : resolvedAt.toString());
        payload.put("url", url);
        String json = alerts.json(payload);
        jdbc.query(AlertSql.RULE_CHANNELS, rs -> {
            String type = rs.getString("type");
            jdbc.queryForList(AlertSql.INSERT_NOTIFICATION, UUID.class, org, rule.id(), eventId, incidentId,
                    rs.getObject("id", UUID.class), type, AlertService.display(type, rs.getString("target")), kind, json);
        }, org, rule.id());
    }

    private TimeWindow window(Instant from, Instant to) {
        return TimeWindow.parse(from.toString(), to.toString(), null, clock);
    }

    @SuppressWarnings("unchecked")
    private static <T> T cached(Map<String, Object> cache, String key, Supplier<T> read) {
        if (cache.containsKey(key)) {
            return (T) cache.get(key);
        }
        T value;
        try {
            value = read.get();
        } catch (RuntimeException e) {
            value = null;
        }
        cache.put(key, value);
        return value;
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
