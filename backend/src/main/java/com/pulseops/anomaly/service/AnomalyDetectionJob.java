package com.pulseops.anomaly.service;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.anomaly.service.SeriesBuilder.Built;
import com.pulseops.anomaly.service.SeriesBuilder.RequestMinute;
import com.pulseops.anomaly.service.SeriesBuilder.SeriesRef;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.jobs.JobLeases;
import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.incident.service.IncidentCorrelator;
import com.pulseops.rca.service.RcaService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

/**
 * Every minute: find services receiving telemetry, build their per-minute series (service and
 * busiest endpoints: request rate, p95, error rate; database p95; pool utilisation), ask the
 * ML service for findings and store them as anomalies (ADR-024). Each organization is
 * processed under its own tenant context; only the discovery query uses app.discovery.
 */
@Component
public class AnomalyDetectionJob {

    private static final Logger log = LoggerFactory.getLogger(AnomalyDetectionJob.class);
    static final int TOP_ENDPOINTS = 10;
    static final int MAX_SERIES_PER_REQUEST = 200;
    static final Duration ACTIVE_WITHIN = Duration.ofMinutes(15);
    /** Telemetry for a minute keeps arriving for a few seconds after it ends. */
    static final Duration EXPORT_LAG = Duration.ofSeconds(20);

    private final JobLeases leases;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final MlClient ml;
    private final IncidentCorrelator correlator;
    private final RcaService rca;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final PulseOpsProperties.Ml settings;
    private final AtomicReference<Status> status = new AtomicReference<>(Status.NEVER_RUN);
    /** Each organization's figures from the latest run; only ever shown to that organization. */
    private final AtomicReference<Map<UUID, Status>> byOrganization = new AtomicReference<>(Map.of());

    public AnomalyDetectionJob(JdbcTemplate jdbc, TransactionTemplate tx, MlClient ml, IncidentCorrelator correlator,
                               RcaService rca, ObjectMapper objectMapper, Clock clock, PulseOpsProperties props,
                               JobLeases leases) {
        this.leases = leases;
        this.correlator = correlator;
        this.rca = rca;
        this.jdbc = jdbc;
        this.tx = tx;
        this.ml = ml;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.settings = props.ml();
    }

    /**
     * Outcome of the latest run. The platform-wide instance (from {@link #runOnce}) is for logs and
     * tests only; organizations see {@link #statusFor} — their own figures, never other tenants'
     * (security audit 2026-12-01). {@code skipReasons} counts series the
     * ML service declined to judge, by reason (e.g. "insufficient history"), so "no findings"
     * can be told apart from "nothing could be judged yet".
     */
    public record Status(boolean enabled, Instant lastRunAt, Instant lastSuccessAt, String lastError,
                         int servicesEvaluated, int seriesEvaluated, int seriesSkipped, Map<String, Integer> skipReasons,
                         int anomaliesFound, int incidentsCreated, int seriesUsualForTimeOfDay) {
        static final Status NEVER_RUN = new Status(true, null, null, null, 0, 0, 0, Map.of(), 0, 0, 0);
    }

    public Status status() {
        Status s = status.get();
        return new Status(settings.detectionEnabled(), s.lastRunAt(), s.lastSuccessAt(), s.lastError(),
                s.servicesEvaluated(), s.seriesEvaluated(), s.seriesSkipped(), s.skipReasons(), s.anomaliesFound(),
                s.incidentsCreated(), s.seriesUsualForTimeOfDay());
    }

    @Scheduled(initialDelayString = "${pulseops.ml.detection-interval:60s}",
            fixedDelayString = "${pulseops.ml.detection-interval:60s}")
    public void scheduledRun() {
        if (settings.detectionEnabled()) {
            leases.runExclusively("anomaly-detection", settings.detectionInterval(), this::runOnce);
        }
    }

    /** One detection pass over every active service. Never throws. */
    public Status runOnce() {
        return runOnce(clock.instant());
    }

    /**
     * One pass evaluating the minutes up to {@code asOf} (tests, manual re-runs). Detection and
     * resolution timestamps always use the real clock.
     */
    public Status runOnce(Instant asOf) {
        Instant now = clock.instant();
        Instant end = evaluationEnd(asOf);
        Instant from = end.minus(Duration.ofMinutes(settings.historyMinutes()));
        int services = 0;
        int series = 0;
        int found = 0;
        int incidents = 0;
        int seasonal = 0;
        Map<String, Integer> skips = new TreeMap<>();
        Map<UUID, Status> perOrg = new HashMap<>();
        String error = null;
        try {
            Map<UUID, List<UUID>> byOrg = discover(asOf.minus(ACTIVE_WITHIN));
            int failedOrganizations = 0;
            for (Map.Entry<UUID, List<UUID>> org : byOrg.entrySet()) {
                Map<String, Integer> orgSkips = new TreeMap<>();
                try {
                    int[] counts = TenantContext.callInOrganization(org.getKey(), () -> {
                        int[] detected = processOrganization(org.getKey(), org.getValue(), from, end, now, orgSkips);
                        IncidentCorrelator.Result correlated = correlator.correlate(org.getKey());
                        analyseIncidents(org.getKey());
                        return new int[]{detected[0], detected[1], correlated.incidentsCreated(), detected[2]};
                    });
                    services += org.getValue().size();
                    series += counts[0];
                    found += counts[1];
                    incidents += counts[2];
                    seasonal += counts[3];
                    orgSkips.forEach((k, v) -> skips.merge(k, v, Integer::sum));
                    perOrg.put(org.getKey(), new Status(settings.detectionEnabled(), now, now, null,
                            org.getValue().size(), counts[0], orgSkips.values().stream().mapToInt(Integer::intValue).sum(),
                            Map.copyOf(orgSkips), counts[1], counts[2], counts[3]));
                } catch (RestClientException e) {
                    throw e;                         // the ML service is down: nothing can be judged
                } catch (RuntimeException e) {
                    // One organization's problem must never stop detection for the others.
                    failedOrganizations++;
                    log.error("Anomaly detection failed for organization {}", org.getKey(), e);
                    perOrg.put(org.getKey(), new Status(settings.detectionEnabled(), now, null,
                            "Detection failed for this organization; the operator's logs have the details", 0, 0, 0,
                            Map.of(), 0, 0, 0));
                }
            }
            if (failedOrganizations > 0) {
                error = "Detection failed for " + failedOrganizations + " organization(s)";
            }
        } catch (RestClientException e) {
            error = "ML service unavailable: " + e.getMessage();
            log.warn("Anomaly detection skipped: {}", error);
        } catch (RuntimeException e) {
            error = "Detection run failed: " + e.getClass().getSimpleName();
            log.error("Anomaly detection run failed", e);
        }
        Status previous = status.get();
        int skipped = skips.values().stream().mapToInt(Integer::intValue).sum();
        Status next = new Status(settings.detectionEnabled(), now, error == null ? now : previous.lastSuccessAt(),
                error, services, series, skipped, Map.copyOf(skips), found, incidents, seasonal);
        status.set(next);
        byOrganization.set(Map.copyOf(perOrg));
        return next;
    }

    /**
     * What one organization may see: run times, the ML-service state (no tenant data) and its own
     * figures. Other organizations' counts and errors are never included.
     */
    public Status statusFor(UUID organizationId) {
        Status global = status();
        Status own = byOrganization.get().get(organizationId);
        boolean mlProblem = global.lastError() != null && global.lastError().startsWith("ML service unavailable");
        String error = mlProblem ? global.lastError() : own == null ? null : own.lastError();
        Instant lastSuccess;
        if (mlProblem) {
            lastSuccess = global.lastSuccessAt();
        } else if (own == null) {
            lastSuccess = global.lastRunAt();       // nothing of this organization's to evaluate: a clean run
        } else {
            lastSuccess = own.lastSuccessAt();      // null when this organization's evaluation failed
        }
        if (own == null) {
            return new Status(global.enabled(), global.lastRunAt(), lastSuccess, error, 0, 0, 0, Map.of(), 0, 0, 0);
        }
        return new Status(global.enabled(), global.lastRunAt(), lastSuccess, error, own.servicesEvaluated(),
                own.seriesEvaluated(), own.seriesSkipped(), own.skipReasons(), own.anomaliesFound(),
                own.incidentsCreated(), own.seriesUsualForTimeOfDay());
    }

    /** Exclusive end of the newest complete minute whose telemetry has had time to arrive. */
    public static Instant evaluationEnd(Instant now) {
        long seconds = now.minus(EXPORT_LAG).getEpochSecond();
        return Instant.ofEpochSecond(Math.floorDiv(seconds, 60) * 60);
    }

    /** Root-cause analysis of new or grown incidents; its failure never fails detection. */
    private void analyseIncidents(UUID orgId) {
        try {
            rca.refreshStale(orgId);
        } catch (RuntimeException | StackOverflowError e) {
            // Pure computation over this organization's data: contain even a stack overflow here.
            log.warn("Root-cause analysis for organization {} failed: {}", orgId, e.toString());
        }
    }

    Map<UUID, List<UUID>> discover(Instant since) {
        return tx.execute(s -> {
            jdbc.queryForObject("SELECT set_config('app.discovery', 'on', true)", String.class);
            Map<UUID, List<UUID>> out = new LinkedHashMap<>();
            jdbc.query(AnomalySql.DISCOVER, rs -> {
                out.computeIfAbsent(rs.getObject("organization_id", UUID.class), k -> new ArrayList<>())
                        .add(rs.getObject("service_id", UUID.class));
            }, Timestamp.from(since));
            return out;
        });
    }

    /** @return {series evaluated, anomalies found} */
    int[] processOrganization(UUID orgId, List<UUID> serviceIds, Instant from, Instant to, Instant now,
                              Map<String, Integer> skips) {
        List<Instant> minutes = SeriesBuilder.minutes(from, to);
        Map<UUID, UUID> projects = new HashMap<>();
        List<Built> all = new ArrayList<>();
        for (UUID serviceId : serviceIds) {
            List<UUID> project = jdbc.query(AnomalySql.SERVICE, (rs, n) -> rs.getObject("project_id", UUID.class),
                    orgId, serviceId);
            if (project.isEmpty()) {
                continue;   // archived or deleted since discovery
            }
            projects.put(serviceId, project.get(0));
            all.addAll(withEarlierDays(orgId, serviceId, seriesFor(orgId, serviceId, minutes, from, to), to));
        }
        int found = 0;
        int usual = 0;
        for (int i = 0; i < all.size(); i += MAX_SERIES_PER_REQUEST) {
            List<Built> chunk = all.subList(i, Math.min(all.size(), i + MAX_SERIES_PER_REQUEST));
            Map<String, SeriesRef> refs = new HashMap<>();
            chunk.forEach(b -> refs.put(b.ref().key(), b.ref()));
            MlClient.DetectResponse response = ml.detect(new MlClient.DetectRequest(
                    chunk.stream().map(Built::series).toList(), settings.evaluationMinutes(), settings.sensitivity()));
            if (response == null) {
                continue;
            }
            if (response.seasonalNormal() != null) {
                usual += response.seasonalNormal();
            }
            if (response.skipped() != null) {
                response.skipped().forEach(k -> skips.merge(skipCategory(k.reason()), 1, Integer::sum));
            }
            if (response.anomalies() == null) {
                continue;
            }
            for (MlClient.Finding f : response.anomalies()) {
                SeriesRef ref = refs.get(f.key());
                if (ref != null) {
                    store(orgId, projects.get(ref.serviceId()), ref, f, now);
                    found++;
                }
            }
        }
        Instant cutoff = now.minus(settings.resolveAfter());
        for (UUID serviceId : projects.keySet()) {
            tx.executeWithoutResult(s -> jdbc.update(AnomalySql.RESOLVE_STALE, orgId, serviceId,
                    Timestamp.from(cutoff)));
        }
        return new int[]{all.size(), found, usual};
    }

    /**
     * The same series around the same time yesterday and a week ago (ADR-037), so a change that is
     * normal for this time of day (a morning ramp-up, a nightly batch) is not reported. Reads at
     * most two short windows per service; a failure here only loses the comparison.
     */
    List<Built> withEarlierDays(UUID orgId, UUID serviceId, List<Built> current, Instant end) {
        if (current.isEmpty()) {
            return current;
        }
        Instant evaluationStart = end.minus(Duration.ofMinutes(settings.evaluationMinutes()));
        Map<String, List<List<MlClient.Point>>> earlier = new HashMap<>();
        try {
            for (Instant[] w : SeriesBuilder.seasonalWindows(evaluationStart, end)) {
                for (Built b : seriesFor(orgId, serviceId, SeriesBuilder.minutes(w[0], w[1]), w[0], w[1])) {
                    earlier.computeIfAbsent(b.ref().key(), k -> new ArrayList<>()).add(b.series().points());
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not read earlier days for service {}: {}", serviceId, e.toString());
            return current;
        }
        return SeriesBuilder.withSeasonal(current, earlier);
    }

    List<Built> seriesFor(UUID orgId, UUID serviceId, List<Instant> minutes, Instant from, Instant to) {
        return build(serviceId, load(orgId, serviceId, from, to), minutes);
    }

    /**
     * One service's per-minute data between {@code from} and {@code to}, as read from storage: the
     * whole service, its busiest endpoints, database calls and pool use. Replay (ADR-038) reads a
     * long period once and builds the series of every minute from it.
     */
    public record ServiceData(Map<Instant, RequestMinute> service, Map<String, Map<Instant, RequestMinute>> endpoints,
                              Map<Instant, double[]> database, Map<Instant, double[]> pool) {
    }

    public ServiceData load(UUID orgId, UUID serviceId, Instant from, Instant to) {
        Timestamp f = Timestamp.from(from);
        Timestamp t = Timestamp.from(to);
        Map<Instant, RequestMinute> service = new HashMap<>();
        jdbc.query(AnomalySql.API_SERVICE_MINUTES, rs -> {
            service.put(rs.getTimestamp("t").toInstant(), requestMinute(rs));
        }, orgId, serviceId, f, t);

        Map<String, Map<Instant, RequestMinute>> endpoints = new LinkedHashMap<>();
        jdbc.query(AnomalySql.API_ENDPOINT_MINUTES, rs -> {
            String scope = rs.getString("http_method") + " " + rs.getString("route_template");
            endpoints.computeIfAbsent(truncate(scope), k -> new HashMap<>())
                    .put(rs.getTimestamp("t").toInstant(), requestMinute(rs));
        }, orgId, serviceId, f, t, TOP_ENDPOINTS, orgId, serviceId, f, t);

        Map<Instant, double[]> db = new HashMap<>();
        jdbc.query(AnomalySql.DB_MINUTES, rs -> {
            db.put(rs.getTimestamp("t").toInstant(), new double[]{rs.getLong("calls"), rs.getDouble("p95")});
        }, orgId, serviceId, f, t);

        Map<Instant, double[]> pool = new HashMap<>();
        jdbc.query(AnomalySql.POOL_MINUTES, rs -> {
            double used = rs.getDouble("used");
            boolean usedNull = rs.wasNull();
            double max = rs.getDouble("max");
            pool.put(rs.getTimestamp("t").toInstant(), new double[]{usedNull ? Double.NaN : used, rs.wasNull() ? 0 : max});
        }, orgId, serviceId, f, t);
        return new ServiceData(service, endpoints, db, pool);
    }

    /** The series sent to the ML service for these minutes; minutes without data count as empty. */
    public static List<Built> build(UUID serviceId, ServiceData data, List<Instant> minutes) {
        List<Built> out = new ArrayList<>(SeriesBuilder.requests(serviceId, SeriesBuilder.SERVICE_SCOPE, minutes,
                data.service()));
        data.endpoints().forEach((scope, perMinute) -> out.addAll(SeriesBuilder.requests(serviceId, scope, minutes,
                perMinute)));
        out.addAll(SeriesBuilder.database(serviceId, minutes, data.database()));
        out.addAll(SeriesBuilder.pool(serviceId, minutes, data.pool()));
        return out;
    }

    private static RequestMinute requestMinute(ResultSet rs) throws SQLException {
        double max = rs.getDouble("max_ms");
        Double maxMs = rs.wasNull() ? null : max;
        Array array = rs.getArray("buckets");
        long[] buckets = new long[0];
        if (array != null) {
            Object[] values = (Object[]) array.getArray();
            buckets = new long[values.length];
            for (int i = 0; i < values.length; i++) {
                buckets[i] = values[i] == null ? 0 : ((Number) values[i]).longValue();
            }
        }
        return new RequestMinute(rs.getLong("requests"), rs.getLong("errors"), maxMs, buckets);
    }

    private void store(UUID orgId, UUID projectId, SeriesRef ref, MlClient.Finding f, Instant now) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("detector", f.detector());
        evidence.put("spread", f.spread());
        evidence.put("baselinePoints", f.baselinePoints());
        evidence.put("evaluationMinutes", settings.evaluationMinutes());
        evidence.put("sensitivity", settings.sensitivity());
        if (f.seasonalExpected() != null) {
            evidence.put("usualForTimeOfDay", f.seasonalExpected());
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(evidence);
        } catch (JsonProcessingException e) {
            json = "{}";
        }
        String evidenceJson = json;
        tx.executeWithoutResult(s -> jdbc.queryForObject(AnomalySql.UPSERT, Boolean.class,
                orgId, projectId, ref.serviceId(), ref.metric(), ref.scope(), f.anomalyType(), f.severity(),
                f.observed(), f.expected(), Math.max(0, f.score()), Timestamp.from(now), Timestamp.from(now),
                Timestamp.from(f.windowStart()), Timestamp.from(f.windowEnd()), evidenceJson, f.reason()));
    }

    /**
     * Groups skip reasons: text before a colon, numbers replaced by N, e.g.
     * "insufficient history: 12 usable baseline points, 30 needed" -> "insufficient history".
     */
    public static String skipCategory(String reason) {
        if (reason == null || reason.isBlank()) {
            return "unspecified";
        }
        int colon = reason.indexOf(':');
        String category = (colon > 0 ? reason.substring(0, colon) : reason).replaceAll("\\d+", "N");
        return category.length() <= 80 ? category : category.substring(0, 80);
    }

    static String truncate(String scope) {
        return scope.length() <= 300 ? scope : scope.substring(0, 300);
    }
}
