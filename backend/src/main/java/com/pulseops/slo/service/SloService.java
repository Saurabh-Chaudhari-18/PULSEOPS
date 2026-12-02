package com.pulseops.slo.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.pulseops.alert.service.AlertService;
import com.pulseops.alert.service.AlertService.RuleRequest;
import com.pulseops.audit.service.AuditService;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.slo.service.SloMath.Counts;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service level objectives and their error budgets (ADR-035). Good and bad requests are counted
 * from the per-minute API aggregates over a rolling window that ends at the last complete minute.
 */
@Service
public class SloService {

    static final Duration EXPORT_LAG = Duration.ofSeconds(60);
    static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "OTHER");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    /** Health figures are reused for this long, so a busy list page does not re-read 30 days each time. */
    private static final Duration CACHE_FOR = Duration.ofSeconds(60);
    private static final int CACHE_LIMIT = 2_000;

    /** What an SLO measures; enough to count its requests. */
    public record Definition(UUID id, UUID organizationId, UUID serviceId, String name, String objective,
                             double targetPercent, Double latencyThresholdMs, int windowDays, String httpMethod,
                             String routeTemplate, Instant updatedAt) {

        int fastBuckets() {
            return latencyThresholdMs == null ? 0 : SloMath.fastBuckets(latencyThresholdMs);
        }
    }

    public record SloInput(String name, String description, UUID serviceId, String objective, Double targetPercent,
                           Double latencyThresholdMs, Integer windowDays, String httpMethod, String routeTemplate) {
    }

    public record Health(String status, Instant windowStart, Instant windowEnd, Instant dataSince, long validRequests,
                         long badRequests, Double sli, Double budgetRemaining, long badRequestsLeft, Double burnRate1h,
                         Double burnRate6h, Double burnRate24h, Double hoursToExhaustion) {
    }

    public record SloView(UUID id, String name, String description, UUID projectId, String projectName, UUID serviceId,
                          String serviceName, String objective, String objectiveText, double targetPercent,
                          Double latencyThresholdMs, int windowDays, String httpMethod, String routeTemplate,
                          long alertRules, Instant createdAt, Instant updatedAt, Health health) {
    }

    public record Point(Instant t, long validRequests, long badRequests, Double sli, Double budgetRemaining) {
    }

    public record RuleRef(UUID id, String name, double burnRate, int windowSeconds, String severity, boolean enabled,
                          long firing) {
    }

    public record SloDetail(SloView slo, int stepSeconds, List<Point> series, List<RuleRef> alertRules) {
    }

    public record SloList(List<SloView> slos, List<Double> latencyThresholds, List<Integer> windows) {
    }

    public record RecommendedAlertsInput(List<UUID> channelIds) {
    }

    private record Cached(Instant at, Health health) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final AlertService alerts;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public SloService(JdbcTemplate jdbc, AuditService audit, AlertService alerts, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.alerts = alerts;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public SloList list(OrgAccess access, UUID projectId, UUID serviceId) {
        Instant end = windowEnd();
        List<SloView> views = new ArrayList<>();
        for (Row r : jdbc.query(SloSql.LIST, (rs, n) -> row(rs), access.organizationId(), projectId, projectId,
                serviceId, serviceId)) {
            views.add(view(r, health(r.def(), end)));
        }
        return new SloList(views, SloMath.LATENCY_THRESHOLDS, SloMath.WINDOWS);
    }

    @Transactional(readOnly = true)
    public SloDetail get(OrgAccess access, UUID id) {
        Row r = find(access.organizationId(), id);
        Instant end = windowEnd();
        Health h = health(r.def(), end);
        int step = r.def().windowDays() <= 14 ? 3_600 : 21_600;
        Instant start = end.minus(Duration.ofDays(r.def().windowDays()));
        List<Point> series = series(r.def(), start, end, step);
        List<RuleRef> rules = jdbc.query(SloSql.RULES, (rs, n) -> new RuleRef(rs.getObject("id", UUID.class),
                rs.getString("name"), rs.getDouble("threshold"), rs.getInt("window_seconds"), rs.getString("severity"),
                rs.getBoolean("enabled"), rs.getLong("firing")), access.organizationId(), id);
        return new SloDetail(view(r, h), step, series, rules);
    }

    /** The SLO a burn-rate rule watches; empty when it no longer exists. Runs in the caller's tenant context. */
    public Optional<Definition> definition(UUID org, UUID id) {
        List<Row> rows = jdbc.query(SloSql.GET, (rs, n) -> row(rs), org, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0).def());
    }

    /** Valid and bad requests of an SLO in [from, to). Runs in the caller's tenant context. */
    public Counts counts(Definition d, Instant from, Instant to) {
        return jdbc.query(SloSql.COUNTS, rs -> {
            rs.next();
            return counts(d, rs);
        }, d.fastBuckets(), d.organizationId(), d.serviceId(), d.httpMethod(), d.httpMethod(), d.routeTemplate(),
                Timestamp.from(from), Timestamp.from(to));
    }

    Health health(Definition d, Instant end) {
        String key = d.id() + "|" + d.updatedAt() + "|" + end;
        Cached c = cache.get(key);
        Instant now = clock.instant();
        if (c != null && c.at().plus(CACHE_FOR).isAfter(now)) {
            return c.health();
        }
        Instant start = end.minus(Duration.ofDays(d.windowDays()));
        Instant[] first = new Instant[1];
        Counts window = jdbc.query(SloSql.COUNTS, rs -> {
            rs.next();
            Timestamp t = rs.getTimestamp("first_bucket");
            first[0] = t == null ? null : t.toInstant();
            return counts(d, rs);
        }, d.fastBuckets(), d.organizationId(), d.serviceId(), d.httpMethod(), d.httpMethod(), d.routeTemplate(),
                Timestamp.from(start), Timestamp.from(end));
        Double b1 = SloMath.burnRate(counts(d, end.minus(Duration.ofHours(1)), end), d.targetPercent());
        Double b6 = SloMath.burnRate(counts(d, end.minus(Duration.ofHours(6)), end), d.targetPercent());
        Double b24 = SloMath.burnRate(counts(d, end.minus(Duration.ofHours(24)), end), d.targetPercent());
        Double remaining = SloMath.budgetRemaining(window, d.targetPercent());
        Duration exhaustion = SloMath.timeToExhaustion(remaining, b6, d.windowDays());
        Health h = new Health(SloMath.status(window, d.targetPercent(), b1, b6).code(), start, end, first[0],
                window.valid(), window.bad(), round(SloMath.sli(window), 6), round(remaining, 4),
                SloMath.badRequestsLeft(window, d.targetPercent()), round(b1, 2), round(b6, 2), round(b24, 2),
                exhaustion == null ? null : round(exhaustion.toMinutes() / 60.0, 1));
        if (cache.size() > CACHE_LIMIT) {
            cache.clear();
        }
        cache.put(key, new Cached(now, h));
        return h;
    }

    List<Point> series(Definition d, Instant start, Instant end, int step) {
        Map<Instant, Counts> byTime = new LinkedHashMap<>();
        jdbc.query(SloSql.SERIES, rs -> {
            byTime.put(rs.getTimestamp("t").toInstant(), counts(d, rs));
        }, step, Timestamp.from(start), d.fastBuckets(), d.organizationId(), d.serviceId(), d.httpMethod(),
                d.httpMethod(), d.routeTemplate(), Timestamp.from(start), Timestamp.from(end));
        Counts total = byTime.values().stream().reduce(Counts.NONE, Counts::plus);
        double allowed = SloMath.budget(d.targetPercent()) * total.valid();
        List<Point> points = new ArrayList<>();
        long cumulativeBad = 0;
        for (Instant t = start; t.isBefore(end); t = t.plusSeconds(step)) {
            Counts c = byTime.getOrDefault(t, Counts.NONE);
            cumulativeBad += c.bad();
            Double remaining = total.valid() == 0 ? null : round(1.0 - cumulativeBad / allowed, 4);
            points.add(new Point(t, c.valid(), c.bad(), round(SloMath.sli(c), 6), remaining));
        }
        return points;
    }

    private static Counts counts(Definition d, ResultSet rs) throws SQLException {
        if ("latency".equals(d.objective())) {
            long measured = rs.getLong("measured");
            return new Counts(measured, measured - rs.getLong("fast"));
        }
        return new Counts(rs.getLong("requests"), rs.getLong("errors"));
    }

    private Instant windowEnd() {
        long s = clock.instant().minus(EXPORT_LAG).getEpochSecond();
        return Instant.ofEpochSecond(Math.floorDiv(s, 60) * 60);
    }

    // ------------------------------------------------------------------------------ changes

    @Transactional
    public SloDetail create(OrgAccess access, SloInput input) {
        Valid v = validate(access, input);
        UUID id;
        try {
            id = jdbc.queryForObject(SloSql.INSERT, UUID.class, access.organizationId(), v.projectId, input.serviceId(),
                    v.name, v.description, v.objective, v.target, v.threshold, v.window, v.method, v.route,
                    access.userId());
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        audit.record(access.userId(), "slo.created", "slo", id, Map.of("objective", v.objective));
        return get(access, id);
    }

    @Transactional
    public SloDetail update(OrgAccess access, UUID id, SloInput input) {
        find(access.organizationId(), id);
        Valid v = validate(access, input);
        try {
            jdbc.update(SloSql.UPDATE, v.projectId, input.serviceId(), v.name, v.description, v.objective, v.target,
                    v.threshold, v.window, v.method, v.route, id, access.organizationId());
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        audit.record(access.userId(), "slo.updated", "slo", id, Map.of("objective", v.objective));
        return get(access, id);
    }

    @Transactional
    public void delete(OrgAccess access, UUID id) {
        if (jdbc.update(SloSql.DELETE, access.organizationId(), id) == 0) {
            throw notFound();
        }
        audit.record(access.userId(), "slo.deleted", "slo", id, Map.of());
    }

    /**
     * The two burn-rate alerts the SRE workbook recommends: a fast burn (14.4× over an hour, which
     * spends 2% of a 30-day budget) and a slow burn (6× over six hours, 5%). Each also needs the
     * rate over a twelfth of its window, so an alert stops soon after the burning does.
     */
    @Transactional
    public SloDetail addRecommendedAlerts(OrgAccess access, UUID id, RecommendedAlertsInput input) {
        Row r = find(access.organizationId(), id);
        List<UUID> channels = input == null || input.channelIds() == null ? List.of()
                : List.copyOf(new LinkedHashSet<>(input.channelIds()));
        String base = r.def().name().length() > 140 ? r.def().name().substring(0, 140) : r.def().name();
        alerts.createRule(access, new RuleRequest(base + ": fast burn",
                "Pages when the error budget would be gone in about two days at this rate.", "slo_burn_rate", "gte",
                SloMath.FAST_BURN, 3_600, "high", true, 20, true, null, null, channels, id));
        alerts.createRule(access, new RuleRequest(base + ": slow burn",
                "Warns when the error budget would be gone in about five days at this rate.", "slo_burn_rate", "gte",
                SloMath.SLOW_BURN, 21_600, "medium", true, 20, true, null, null, channels, id));
        return get(access, id);
    }

    private record Valid(UUID projectId, String name, String description, String objective, double target,
                         Double threshold, int window, String method, String route) {
    }

    private Valid validate(OrgAccess access, SloInput in) {
        if (in == null) {
            throw ApiException.badRequest("VALIDATION_FAILED", "A body is required");
        }
        String name = in.name() == null ? "" : in.name().trim();
        if (name.length() < 2 || name.length() > 160 || CONTROL.matcher(name).find()) {
            throw ApiException.badRequest("INVALID_NAME", "Give the SLO a name of 2 to 160 characters");
        }
        String description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        if (description != null && description.length() > 1000) {
            throw ApiException.badRequest("INVALID_DESCRIPTION", "The description may be at most 1000 characters");
        }
        if (in.serviceId() == null) {
            throw ApiException.badRequest("SERVICE_REQUIRED", "Choose the service the SLO is about");
        }
        List<UUID> project = jdbc.queryForList(SloSql.SERVICE_PROJECT, UUID.class, access.organizationId(), in.serviceId());
        if (project.isEmpty()) {
            throw ApiException.notFound("SERVICE_NOT_FOUND", "No such service");
        }
        String objective = in.objective() == null ? "" : in.objective().trim().toLowerCase(Locale.ROOT);
        if (!objective.equals("availability") && !objective.equals("latency")) {
            throw ApiException.badRequest("INVALID_OBJECTIVE", "objective must be availability or latency");
        }
        SloMath.validateTarget(in.targetPercent());
        SloMath.validateWindow(in.windowDays());
        Double threshold = null;
        if (objective.equals("latency")) {
            if (in.latencyThresholdMs() == null) {
                throw ApiException.badRequest("INVALID_THRESHOLD", "A latency SLO needs latencyThresholdMs");
            }
            SloMath.fastBuckets(in.latencyThresholdMs());
            threshold = in.latencyThresholdMs();
        }
        String method = in.httpMethod() == null || in.httpMethod().isBlank() ? null
                : in.httpMethod().trim().toUpperCase(Locale.ROOT);
        String route = in.routeTemplate() == null || in.routeTemplate().isBlank() ? null : in.routeTemplate().trim();
        if ((method == null) != (route == null)) {
            throw ApiException.badRequest("INVALID_ENDPOINT", "Give both the method and the route, or neither");
        }
        if (method != null && !METHODS.contains(method)) {
            throw ApiException.badRequest("INVALID_METHOD", "Unknown HTTP method: " + method);
        }
        if (route != null && (!route.startsWith("/") || route.length() > 300 || CONTROL.matcher(route).find())) {
            throw ApiException.badRequest("INVALID_ENDPOINT", "The route must start with / and be at most 300 characters");
        }
        return new Valid(project.get(0), name, description, objective, in.targetPercent(), threshold, in.windowDays(),
                method, route);
    }

    // ------------------------------------------------------------------------------ helpers

    private record Row(Definition def, String description, UUID projectId, String projectName, String serviceName,
                       long alertRules, Instant createdAt) {
    }

    private Row find(UUID org, UUID id) {
        List<Row> rows = jdbc.query(SloSql.GET, (rs, n) -> row(rs), org, id);
        if (rows.isEmpty()) {
            throw notFound();
        }
        return rows.get(0);
    }

    private static Row row(ResultSet rs) throws SQLException {
        double threshold = rs.getDouble("latency_threshold_ms");
        Double latency = rs.wasNull() ? null : threshold;
        Definition d = new Definition(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("service_id", UUID.class),
                rs.getString("name"), rs.getString("objective"), rs.getBigDecimal("target_percent").doubleValue(), latency,
                rs.getInt("window_days"), rs.getString("http_method"), rs.getString("route_template"),
                rs.getTimestamp("updated_at").toInstant());
        return new Row(d, rs.getString("description"), rs.getObject("project_id", UUID.class),
                rs.getString("project_name"), rs.getString("service_name"), rs.getLong("alert_rules"),
                rs.getTimestamp("created_at").toInstant());
    }

    private SloView view(Row r, Health h) {
        Definition d = r.def();
        return new SloView(d.id(), d.name(), r.description(), r.projectId(), r.projectName(), d.serviceId(),
                r.serviceName(), d.objective(), SloMath.describe(d.objective(), d.targetPercent(), d.latencyThresholdMs()),
                d.targetPercent(), d.latencyThresholdMs(), d.windowDays(), d.httpMethod(), d.routeTemplate(),
                r.alertRules(), r.createdAt(), d.updatedAt(), h);
    }

    private static Double round(Double v, int places) {
        if (v == null || v.isNaN() || v.isInfinite()) {
            return null;
        }
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }

    private static ApiException notFound() {
        return ApiException.notFound("SLO_NOT_FOUND", "No such SLO");
    }

    private static ApiException nameTaken() {
        return ApiException.conflict("SLO_NAME_TAKEN", "Another SLO already has this name");
    }
}
