package com.pulseops.rca.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.explore.service.ExploreViews.TraceSummary;
import com.pulseops.explore.service.TraceExplorerService;
import com.pulseops.monitoring.service.ApiMonitoringService;
import com.pulseops.monitoring.service.DatabaseMonitoringService;
import com.pulseops.monitoring.service.DatabaseViews.CallView;
import com.pulseops.monitoring.service.DatabaseViews.ConnectionPool;
import com.pulseops.monitoring.service.DatabaseViews.DatabaseSummary;
import com.pulseops.monitoring.service.DatabaseViews.OperationView;
import com.pulseops.monitoring.service.DatabaseViews.PoolPoint;
import com.pulseops.monitoring.service.MonitoringViews.RuntimeMetrics;
import com.pulseops.monitoring.service.MonitoringViews.RuntimePoint;
import com.pulseops.monitoring.service.MonitoringViews.ServiceSummary;
import com.pulseops.monitoring.service.RuntimeMetricsService;
import com.pulseops.monitoring.service.TimeWindow;
import com.pulseops.rca.service.RcaSignals.Api;
import com.pulseops.rca.service.RcaSignals.Database;
import com.pulseops.rca.service.RcaSignals.Dependency;
import com.pulseops.rca.service.RcaSignals.DeploymentFact;
import com.pulseops.rca.service.RcaSignals.LogPattern;
import com.pulseops.rca.service.RcaSignals.Pair;
import com.pulseops.rca.service.RcaSignals.Pool;
import com.pulseops.rca.service.RcaSignals.Runtime;
import com.pulseops.rca.service.RcaSignals.ServiceSignals;
import com.pulseops.rca.service.RcaSignals.Statement;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Not transactional on purpose: each read runs in its own read-only transaction, so one
 * missing signal (e.g. a service removed meanwhile) cannot abort the others.
 *
 * Collects the signals of one service for an incident period and the baseline before it, by
 * reusing the monitoring read models (so the analysis sees exactly what the dashboards show).
 * A signal that cannot be read is left out (null), never guessed.
 */
@Component
public class SignalCollector {

    private static final Logger log = LoggerFactory.getLogger(SignalCollector.class);

    private final JdbcTemplate jdbc;
    private final ApiMonitoringService api;
    private final DatabaseMonitoringService database;
    private final RuntimeMetricsService runtime;
    private final TraceExplorerService traces;
    private final Clock clock;

    public SignalCollector(JdbcTemplate jdbc, ApiMonitoringService api, DatabaseMonitoringService database,
                           RuntimeMetricsService runtime, TraceExplorerService traces, Clock clock) {
        this.jdbc = jdbc;
        this.api = api;
        this.database = database;
        this.runtime = runtime;
        this.traces = traces;
        this.clock = clock;
    }

    /** Access used by background analysis: organization scope only, no user. */
    public static OrgAccess systemAccess(UUID orgId) {
        return new OrgAccess(orgId, null, null, null, "SYSTEM", Set.of());
    }

    public ServiceSignals collect(OrgAccess access, UUID serviceId, String serviceName, Instant baselineFrom,
                                  Instant from, Instant to) {
        TimeWindow now = window(from, to);
        TimeWindow base = window(baselineFrom, from);

        ServiceSummary apiNow = quietly("api", () -> api.summary(access, serviceId, now));
        ServiceSummary apiBase = quietly("api baseline", () -> api.summary(access, serviceId, base));
        Api apiSignals = apiNow == null ? null : new Api(apiNow.requests(), apiBase == null ? 0 : apiBase.requests(),
                Pair.of(apiNow.requestsPerSecond(), apiBase == null ? null : apiBase.requestsPerSecond()),
                Pair.of(apiNow.requests() > 0 ? apiNow.errorRate() : null,
                        apiBase == null || apiBase.requests() == 0 ? null : apiBase.errorRate()),
                Pair.of(apiNow.p95Ms(), apiBase == null ? null : apiBase.p95Ms()),
                Pair.of(apiNow.avgMs(), apiBase == null ? null : apiBase.avgMs()));

        Database dbSignals = databaseSignals(access, serviceId, now, base, apiNow);
        Pool pool = poolSignals(access, serviceId, now);
        Runtime rt = runtimeSignals(access, serviceId, now);
        List<Dependency> dependencies = dependencies(access.organizationId(), serviceId, baselineFrom, from, to);
        List<LogPattern> patterns = logPatterns(access.organizationId(), serviceId, baselineFrom, from, to);
        List<String> slow = traceIds(access, now, new TraceExplorerService.TraceFilter(serviceId, null, false, null, "slowest"));
        List<String> failing = traceIds(access, now, new TraceExplorerService.TraceFilter(serviceId, null, true, null, "slowest"));
        List<DeploymentFact> deployments = deployments(access.organizationId(), serviceId, from, to);
        return new ServiceSignals(serviceId, serviceName, apiSignals, dbSignals, pool, rt, dependencies, patterns, slow,
                failing, deployments);
    }

    static TimeWindow windowOf(Instant from, Instant to, Clock clock) {
        return TimeWindow.parse(from.toString(), to.toString(), null, clock);
    }

    private TimeWindow window(Instant from, Instant to) {
        return windowOf(from, to, clock);
    }

    private Database databaseSignals(OrgAccess access, UUID serviceId, TimeWindow now, TimeWindow base,
                                     ServiceSummary apiNow) {
        DatabaseSummary dbNow = quietly("db", () -> database.summary(access, serviceId, now, null));
        if (dbNow == null || dbNow.calls() == 0) {
            return null;
        }
        DatabaseSummary dbBase = quietly("db baseline", () -> database.summary(access, serviceId, base, null));
        List<OperationView> opsNow = quietly("operations", () -> database.operations(access, serviceId, now, "total_time",
                null, 1, null).operations());
        Statement top = null;
        if (opsNow != null && !opsNow.isEmpty()) {
            OperationView op = opsNow.get(0);
            List<OperationView> opsBase = quietly("operations baseline", () -> database.operations(access, serviceId,
                    base, "total_time", null, 200, null).operations());
            Double baseP95 = opsBase == null ? null : opsBase.stream()
                    .filter(o -> Objects.equals(o.operation(), op.operation())).map(OperationView::p95Ms)
                    .filter(Objects::nonNull).findFirst().orElse(null);
            top = new Statement(op.operation(), op.table(), op.calls(), Pair.of(op.p95Ms(), baseP95), op.shareOfTime(),
                    op.slowestTraceId());
        }
        Double share = null;
        if (apiNow != null && apiNow.avgMs() != null && apiNow.requests() > 0) {
            double requestTime = apiNow.avgMs() * apiNow.requests();
            share = requestTime <= 0 ? null : Math.min(1.0, dbNow.totalMs() / requestTime);
        }
        List<String> messages = new ArrayList<>();
        if (dbNow.errors() > 0) {
            List<CallView> failed = quietly("failed calls", () -> database.calls(access, serviceId, now, 0.0, true, 50).calls());
            if (failed != null) {
                Map<String, Long> counts = new LinkedHashMap<>();
                failed.stream().map(CallView::errorMessage).filter(Objects::nonNull)
                        .forEach(m -> counts.merge(m, 1L, Long::sum));
                counts.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(3)
                        .forEach(e -> messages.add(e.getKey()));
            }
        }
        return new Database(dbNow.calls(), Pair.of(dbNow.p95Ms(), dbBase == null || dbBase.calls() == 0 ? null : dbBase.p95Ms()),
                Pair.of(dbNow.errorRate(), dbBase == null || dbBase.calls() == 0 ? null : dbBase.errorRate()),
                dbNow.errors(), dbNow.slowCalls(), share, top, List.copyOf(messages));
    }

    private Pool poolSignals(OrgAccess access, UUID serviceId, TimeWindow now) {
        ConnectionPool pool = quietly("pool", () -> database.pool(access, serviceId, now));
        if (pool == null || !pool.available()) {
            return null;
        }
        return new Pool(max(pool.points(), PoolPoint::used), max(pool.points(), PoolPoint::max),
                max(pool.points(), PoolPoint::pending));
    }

    private Runtime runtimeSignals(OrgAccess access, UUID serviceId, TimeWindow now) {
        RuntimeMetrics rt = quietly("runtime", () -> runtime.runtime(access, serviceId, now));
        if (rt == null || !rt.available()) {
            return null;
        }
        Double heap = null;
        for (RuntimePoint p : rt.points()) {
            if (p.heapUsedBytes() != null && p.heapLimitBytes() != null && p.heapLimitBytes() > 0) {
                double r = p.heapUsedBytes() / p.heapLimitBytes();
                heap = heap == null ? r : Math.max(heap, r);
            }
        }
        return new Runtime(max(rt.points(), RuntimePoint::cpuUtilization), heap);
    }

    private List<Dependency> dependencies(UUID org, UUID serviceId, Instant baselineFrom, Instant from, Instant to) {
        Timestamp start = Timestamp.from(from);
        List<Dependency> out = quietly("dependencies", () -> jdbc.query(RcaSql.DEPENDENCIES, (rs, n) -> {
            double p95Now = rs.getDouble("p95_now");
            Double now = rs.wasNull() ? null : p95Now;
            double p95Base = rs.getDouble("p95_base");
            Double base = rs.wasNull() ? null : p95Base;
            return new Dependency(rs.getString("name"), rs.getLong("calls_now"), rs.getLong("errors_now"),
                    Pair.of(now, base), rs.getString("slowest_trace"));
        }, start, start, start, start, start, org, serviceId, Timestamp.from(baselineFrom), Timestamp.from(to)));
        return out == null ? List.of() : List.copyOf(out);
    }

    /** Deployments from an hour before the problem began until its end (ADR-031). */
    private List<DeploymentFact> deployments(UUID org, UUID serviceId, Instant from, Instant to) {
        List<DeploymentFact> out = quietly("deployments", () -> jdbc.query(RcaSql.DEPLOYMENTS, (rs, n) ->
                new DeploymentFact(rs.getString("version"), rs.getString("previous_version"),
                        rs.getTimestamp("deployed_at").toInstant(), rs.getString("source"), rs.getString("environment"),
                        rs.getString("commit_sha")),
                org, serviceId, Timestamp.from(from.minus(RootCauseRules.DEPLOYMENT_LOOKBACK)), Timestamp.from(to)));
        return out == null ? List.of() : List.copyOf(out);
    }

    private List<LogPattern> logPatterns(UUID org, UUID serviceId, Instant baselineFrom, Instant from, Instant to) {
        record Line(String level, String message, String traceId, boolean inPeriod) {
        }
        List<Line> lines = quietly("logs", () -> jdbc.query(RcaSql.LOG_LINES, (rs, n) -> new Line(rs.getString("level"),
                rs.getString("message"), rs.getString("trace_id"), rs.getBoolean("in_period")),
                Timestamp.from(from), org, serviceId, Timestamp.from(baselineFrom), Timestamp.from(to)));
        if (lines == null) {
            return List.of();
        }
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, Line> samples = new LinkedHashMap<>();
        for (Line l : lines) {
            String key = l.level() + " " + LogFingerprints.of(l.message());
            long[] c = counts.computeIfAbsent(key, k -> new long[2]);
            c[l.inPeriod() ? 0 : 1]++;
            samples.putIfAbsent(key, l); // newest first: the sample is the latest line of that shape
        }
        return counts.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[0] - e.getValue()[1]).reversed())
                .limit(10)
                .map(e -> {
                    Line s = samples.get(e.getKey());
                    return new LogPattern(LogFingerprints.of(s.message()), s.message(), s.level(), e.getValue()[0],
                            e.getValue()[1], s.traceId());
                }).toList();
    }

    private List<String> traceIds(OrgAccess access, TimeWindow window, TraceExplorerService.TraceFilter filter) {
        List<TraceSummary> found = quietly("traces", () -> traces.search(access, window, filter, null, 3).traces());
        return found == null ? List.of() : found.stream().map(TraceSummary::traceId).toList();
    }

    private static <T> Double max(List<T> points, java.util.function.Function<T, Double> field) {
        Double best = null;
        for (T p : points) {
            Double v = field.apply(p);
            if (v != null && (best == null || v > best)) {
                best = v;
            }
        }
        return best;
    }

    private static <T> T quietly(String what, Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            log.debug("Root-cause analysis could not read {}: {}", what, e.toString());
            return null;
        }
    }
}
