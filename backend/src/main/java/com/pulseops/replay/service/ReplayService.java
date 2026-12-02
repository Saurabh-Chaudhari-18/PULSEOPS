package com.pulseops.replay.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

import jakarta.annotation.PreDestroy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.anomaly.service.AnomalyDetectionJob;
import com.pulseops.anomaly.service.AnomalyDetectionJob.ServiceData;
import com.pulseops.anomaly.service.MlClient;
import com.pulseops.anomaly.service.SeriesBuilder;
import com.pulseops.anomaly.service.SeriesBuilder.Built;
import com.pulseops.anomaly.service.SeriesBuilder.SeriesRef;
import com.pulseops.audit.service.AuditService;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.rca.service.RcaService;
import com.pulseops.rca.service.RcaService.HypothesisView;
import com.pulseops.rca.service.RcaService.Period;
import com.pulseops.rca.service.RcaSignals;
import com.pulseops.rca.service.SignalCollector;
import com.pulseops.replay.service.ReplayEngine.Detected;
import com.pulseops.replay.service.ReplayEngine.Group;
import com.pulseops.replay.service.ReplayEngine.Tracked;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

/**
 * Replay (ADR-038): anomaly detection over a past period, minute by minute, on telemetry that is
 * already stored. It sends the ML service exactly what live detection would have sent at each
 * minute, follows the live rules for anomalies and incidents ({@link ReplayEngine}), runs the
 * root-cause analysis of each incident it finds, and stores the results apart from live data:
 * nobody is notified and nothing live changes.
 *
 * <p>Replays run one at a time on a background thread, at most one per organization. A replay
 * reads its whole period once per service and builds each minute's series in memory.</p>
 */
@Service
public class ReplayService {

    private static final Logger log = LoggerFactory.getLogger(ReplayService.class);

    static final Duration MIN_PERIOD = Duration.ofMinutes(15);
    static final Duration MAX_PERIOD = Duration.ofHours(72);
    static final int KEEP = 20;
    static final int LIST_LIMIT = 50;
    /** A queued or running replay without a heartbeat for this long was lost with its server. */
    static final int STALE_SECONDS = 120;
    static final int MAX_SERIES_PER_REQUEST = 200;
    static final Set<String> SENSITIVITIES = Set.of("low", "medium", "high");
    static final String NOTE = "Found by replaying detection over stored telemetry. Nobody was notified, and live "
            + "anomalies and incidents were not changed.";

    // ------------------------------------------------------------------------------- views

    public record ReplayInput(Instant from, Instant to, UUID projectId, UUID serviceId, String sensitivity) {
    }

    public record Summary(int services, int minutes, int seriesEvaluated, int seriesSkipped,
                          Map<String, Integer> skipReasons, int anomaliesFound, int incidentsFound,
                          int evaluationMinutes, int historyMinutes, Long durationMs) {
        static final Summary EMPTY = new Summary(0, 0, 0, 0, Map.of(), 0, 0, 0, 0, null);
    }

    public record RunView(UUID id, Instant from, Instant to, UUID projectId, String projectName, UUID serviceId,
                          String serviceName, String sensitivity, String status, boolean cancelRequested,
                          int minutesDone, int minutesTotal, double progress, Summary summary, String error,
                          Instant createdAt, Instant startedAt, Instant finishedAt, String createdByName) {
    }

    public record Limits(int minMinutes, int maxHours, int keep) {
    }

    public record ReplayList(List<RunView> replays, Limits limits) {
    }

    public record AnomalyView(UUID id, UUID incidentId, UUID serviceId, String serviceName, String metric,
                              String scope, String anomalyType, String severity, Double observedValue,
                              Double expectedValue, double score, String reason, Instant detectedAt, Instant lastSeenAt,
                              Instant windowStart, Instant windowEnd, Instant endedAt, int occurrences) {
    }

    public record IncidentView(UUID id, UUID projectId, String projectName, String title, String summary,
                               String severity, Instant startedAt, Instant endedAt, List<String> services,
                               Period period, Period baseline, List<HypothesisView> hypotheses,
                               String analysisError, List<AnomalyView> anomalies) {
    }

    public record ReplayDetail(RunView replay, List<IncidentView> incidents, List<AnomalyView> otherAnomalies,
                               String note) {
    }

    // ------------------------------------------------------------------------------- state

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AnomalyDetectionJob detection;
    private final MlClient ml;
    private final RcaService rca;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final PulseOpsProperties.Ml settings;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pulseops-replay");
        t.setDaemon(true);
        return t;
    });
    /** Runs this instance has queued or is running, and their organization. */
    private final Map<UUID, UUID> held = new ConcurrentHashMap<>();

    public ReplayService(JdbcTemplate jdbc, TransactionTemplate tx, AnomalyDetectionJob detection, MlClient ml,
                         RcaService rca, AuditService audit, ObjectMapper objectMapper, Clock clock,
                         PulseOpsProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.detection = detection;
        this.ml = ml;
        this.rca = rca;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.settings = props.ml();
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    // ------------------------------------------------------------------------------- reading

    public ReplayList list(OrgAccess access) {
        UUID org = access.organizationId();
        markStale(org);
        List<RunView> runs = jdbc.query(ReplaySql.LIST, (rs, n) -> run(rs), org, LIST_LIMIT);
        return new ReplayList(runs, new Limits((int) MIN_PERIOD.toMinutes(), (int) MAX_PERIOD.toHours(), KEEP));
    }

    public ReplayDetail get(OrgAccess access, UUID id) {
        UUID org = access.organizationId();
        markStale(org);
        RunView run = runOf(org, id);
        List<AnomalyView> anomalies = jdbc.query(ReplaySql.ANOMALIES, (rs, n) -> anomaly(rs), org, id);
        Map<UUID, List<AnomalyView>> byIncident = new LinkedHashMap<>();
        List<AnomalyView> other = new ArrayList<>();
        for (AnomalyView a : anomalies) {
            if (a.incidentId() == null) {
                other.add(a);
            } else {
                byIncident.computeIfAbsent(a.incidentId(), k -> new ArrayList<>()).add(a);
            }
        }
        List<IncidentView> incidents = jdbc.query(ReplaySql.INCIDENTS, (rs, n) -> {
            UUID incidentId = rs.getObject("id", UUID.class);
            List<AnomalyView> linked = byIncident.getOrDefault(incidentId, List.of());
            Map<String, Object> analysis = parse(rs.getString("analysis"));
            return new IncidentView(incidentId, rs.getObject("project_id", UUID.class), rs.getString("project_name"),
                    rs.getString("title"), rs.getString("summary"), rs.getString("severity"),
                    instant(rs, "started_at"), instant(rs, "ended_at"),
                    linked.stream().map(AnomalyView::serviceName).distinct().toList(),
                    period(analysis.get("period")), period(analysis.get("baseline")), hypotheses(analysis),
                    analysis.get("error") == null ? null : analysis.get("error").toString(), linked);
        }, org, id);
        return new ReplayDetail(run, incidents, other, NOTE);
    }

    // ------------------------------------------------------------------------------- changes

    public RunView create(OrgAccess access, ReplayInput input) {
        UUID org = access.organizationId();
        if (input == null || input.from() == null || input.to() == null) {
            throw ApiException.badRequest("INVALID_PERIOD", "Choose when the period starts and ends");
        }
        Instant latest = AnomalyDetectionJob.evaluationEnd(clock.instant());
        Instant from = input.from().truncatedTo(ChronoUnit.MINUTES);
        Instant to = input.to().truncatedTo(ChronoUnit.MINUTES);
        if (to.isAfter(latest)) {
            to = latest;                                   // "until now" ends at the newest complete minute
        }
        if (!from.isBefore(to)) {
            throw ApiException.badRequest("INVALID_PERIOD", "The period must start before it ends, and in the past");
        }
        Duration length = Duration.between(from, to);
        if (length.compareTo(MIN_PERIOD) < 0) {
            throw ApiException.badRequest("PERIOD_TOO_SHORT",
                    "Replay at least " + MIN_PERIOD.toMinutes() + " minutes: detection compares several minutes");
        }
        if (length.compareTo(MAX_PERIOD) > 0) {
            throw ApiException.badRequest("PERIOD_TOO_LONG", "Replay at most " + MAX_PERIOD.toHours() + " hours at a time");
        }
        String sensitivity = input.sensitivity() == null || input.sensitivity().isBlank() ? settings.sensitivity()
                : input.sensitivity().trim().toLowerCase(Locale.ROOT);
        if (!SENSITIVITIES.contains(sensitivity)) {
            throw ApiException.badRequest("INVALID_SENSITIVITY", "Sensitivity is low, medium or high");
        }
        UUID projectId = input.projectId();
        UUID serviceId = input.serviceId();
        if (serviceId != null) {
            List<UUID> project = jdbc.queryForList(ReplaySql.SERVICE_OF, UUID.class, org, serviceId);
            if (project.isEmpty()) {
                throw ApiException.notFound("SERVICE_NOT_FOUND", "No such service");
            }
            if (projectId != null && !projectId.equals(project.get(0))) {
                throw ApiException.badRequest("SERVICE_NOT_IN_PROJECT", "That service belongs to another application");
            }
            projectId = project.get(0);
        } else if (projectId != null && jdbc.queryForList(ReplaySql.PROJECT_OF, UUID.class, org, projectId).isEmpty()) {
            throw ApiException.notFound("PROJECT_NOT_FOUND", "No such application");
        }
        if (services(org, projectId, serviceId, from, to).isEmpty()) {
            throw ApiException.badRequest("NO_DATA", "There are no requests or database calls in this period to replay");
        }
        markStale(org);
        UUID scopeProject = projectId;
        Instant periodFrom = from;
        Instant periodTo = to;
        UUID id;
        try {
            id = tx.execute(s -> {
                UUID created = jdbc.queryForObject(ReplaySql.INSERT, UUID.class, org, scopeProject, serviceId,
                        Timestamp.from(periodFrom), Timestamp.from(periodTo), sensitivity,
                        (int) Duration.between(periodFrom, periodTo).toMinutes(), access.userId());
                jdbc.update(ReplaySql.PRUNE, org, org, KEEP);
                return created;
            });
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("REPLAY_RUNNING", "A replay is already running. Wait for it or cancel it first");
        }
        audit.record(access.userId(), "replay.created", "replay", id, Map.of("from", from.toString(),
                "to", to.toString(), "sensitivity", sensitivity));
        held.put(id, org);
        try {
            worker.submit(() -> execute(org, id));
        } catch (RejectedExecutionException e) {
            held.remove(id);
            finish(org, id, "failed", "The server is shutting down. Run the replay again.", Summary.EMPTY, 0);
        }
        return runOf(org, id);
    }

    public RunView cancel(OrgAccess access, UUID id) {
        UUID org = access.organizationId();
        runOf(org, id);
        tx.executeWithoutResult(s -> {
            jdbc.update(ReplaySql.REQUEST_CANCEL, org, id);
            jdbc.update(ReplaySql.CANCEL_QUEUED, org, id);
        });
        audit.record(access.userId(), "replay.cancelled", "replay", id, Map.of());
        return runOf(org, id);
    }

    public void delete(OrgAccess access, UUID id) {
        UUID org = access.organizationId();
        RunView run = runOf(org, id);
        if (jdbc.update(ReplaySql.DELETE, org, id) == 0) {
            throw ApiException.conflict("REPLAY_RUNNING", "Cancel the replay before deleting it");
        }
        audit.record(access.userId(), "replay.deleted", "replay", id, Map.of("status", run.status()));
    }

    /** Waiting runs of this instance stay alive while an earlier one runs. */
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    void heartbeat() {
        held.forEach((id, org) -> {
            try {
                TenantContext.callInOrganization(org, () -> jdbc.update(ReplaySql.HEARTBEAT, org, id));
            } catch (RuntimeException e) {
                log.debug("Replay heartbeat for {} failed: {}", id, e.toString());
            }
        });
    }

    // ------------------------------------------------------------------------------- running

    private record Scope(Instant from, Instant to, UUID projectId, UUID serviceId, String sensitivity) {
    }

    private record ServiceRef(UUID id, UUID projectId, String name) {
    }

    private static final class Cancelled extends RuntimeException {
        Cancelled() {
            super(null, null, false, false);
        }
    }

    void execute(UUID org, UUID id) {
        try {
            TenantContext.callInOrganization(org, () -> {
                run(org, id);
                return null;
            });
        } catch (RuntimeException e) {
            log.error("Replay {} failed", id, e);
        } finally {
            held.remove(id);
        }
    }

    private void run(UUID org, UUID id) {
        List<Scope> claimed = jdbc.query(ReplaySql.CLAIM, (rs, n) -> new Scope(instant(rs, "period_from"),
                instant(rs, "period_to"), rs.getObject("project_id", UUID.class), rs.getObject("service_id", UUID.class),
                rs.getString("sensitivity")), org, id);
        if (claimed.isEmpty()) {
            jdbc.update(ReplaySql.CANCEL_QUEUED, org, id);      // cancelled while it waited
            return;
        }
        Scope scope = claimed.get(0);
        long started = System.nanoTime();
        int[] minutesDone = {0};
        try {
            Result result = replay(org, id, scope, minutesDone);
            Summary summary = new Summary(result.services, result.minutes, result.seriesEvaluated,
                    result.skips.values().stream().mapToInt(Integer::intValue).sum(), Map.copyOf(result.skips),
                    result.anomalies.size(), result.incidents.size(), settings.evaluationMinutes(),
                    settings.historyMinutes(), (System.nanoTime() - started) / 1_000_000);
            List<StoredIncident> analysed = analyse(org, scope, result.incidents);
            tx.executeWithoutResult(s -> {
                store(org, id, analysed, result.anomalies);
                jdbc.update(ReplaySql.FINISH, "done", null, json(summary), result.minutes, org, id);
            });
            log.info("Replay {} of organization {}: {} minute(s), {} anomaly(ies), {} incident(s)", id, org,
                    result.minutes, result.anomalies.size(), result.incidents.size());
        } catch (Cancelled e) {
            finish(org, id, "cancelled", null, Summary.EMPTY, minutesDone[0]);
        } catch (RestClientException e) {
            log.warn("Replay {} stopped: ML service unavailable: {}", id, e.getMessage());
            finish(org, id, "failed", "The ML service could not be reached. Start it and run the replay again.",
                    Summary.EMPTY, minutesDone[0]);
        } catch (RuntimeException e) {
            log.error("Replay {} failed", id, e);
            finish(org, id, "failed", "The replay failed (" + e.getClass().getSimpleName()
                    + "). The server log has the details.", Summary.EMPTY, minutesDone[0]);
        }
    }

    private void finish(UUID org, UUID id, String status, String error, Summary summary, int minutes) {
        TenantContext.callInOrganization(org, () -> jdbc.update(ReplaySql.FINISH, status, error, json(summary),
                minutes, org, id));
    }

    private static final class Result {
        int services;
        int minutes;
        int seriesEvaluated;
        final Map<String, Integer> skips = new TreeMap<>();
        List<Tracked> anomalies = List.of();
        List<Group> incidents = List.of();
    }

    /** The detection passes, one per minute of the period. */
    private Result replay(UUID org, UUID id, Scope scope, int[] minutesDone) {
        Result result = new Result();
        Duration history = Duration.ofMinutes(settings.historyMinutes());
        Duration evaluation = Duration.ofMinutes(settings.evaluationMinutes());
        Duration margin = Duration.ofMinutes(SeriesBuilder.SEASONAL_MARGIN_MINUTES);
        List<ServiceRef> services = services(org, scope.projectId(), scope.serviceId(), scope.from(), scope.to());
        result.services = services.size();

        Map<UUID, ServiceData> current = new HashMap<>();
        Map<UUID, Map<Integer, ServiceData>> earlier = new HashMap<>();
        for (ServiceRef s : services) {
            current.put(s.id(), detection.load(org, s.id(), scope.from().minus(history), scope.to()));
            Map<Integer, ServiceData> days = new HashMap<>();
            for (int d : SeriesBuilder.SEASONAL_DAYS) {
                Duration back = Duration.ofDays(d);
                days.put(d, detection.load(org, s.id(), scope.from().minus(evaluation).minus(back).minus(margin),
                        scope.to().minus(back).plus(margin)));
            }
            earlier.put(s.id(), days);
            checkStop();
        }
        Map<UUID, ServiceRef> byId = services.stream().collect(Collectors.toMap(ServiceRef::id, s -> s));

        ReplayEngine engine = new ReplayEngine(settings.resolveAfter());
        long lastProgress = System.nanoTime();
        int step = 0;
        for (Instant t = scope.from().plusSeconds(60); !t.isAfter(scope.to()); t = t.plusSeconds(60)) {
            checkStop();
            List<Instant> minutes = SeriesBuilder.minutes(t.minus(history), t);
            List<Instant[]> windows = SeriesBuilder.seasonalWindows(t.minus(evaluation), t);
            List<Built> all = new ArrayList<>();
            for (ServiceRef s : services) {
                List<Built> built = AnomalyDetectionJob.build(s.id(), current.get(s.id()), minutes);
                if (built.isEmpty()) {
                    continue;
                }
                Map<String, List<List<MlClient.Point>>> seasonal = new HashMap<>();
                for (int i = 0; i < windows.size(); i++) {
                    Instant[] w = windows.get(i);
                    ServiceData day = earlier.get(s.id()).get(SeriesBuilder.SEASONAL_DAYS.get(i));
                    for (Built b : AnomalyDetectionJob.build(s.id(), day, SeriesBuilder.minutes(w[0], w[1]))) {
                        seasonal.computeIfAbsent(b.ref().key(), k -> new ArrayList<>()).add(b.series().points());
                    }
                }
                all.addAll(SeriesBuilder.withSeasonal(built, seasonal));
            }
            engine.step(t, detect(all, scope.sensitivity(), byId, result));
            result.seriesEvaluated += all.size();
            step++;
            minutesDone[0] = step;
            if (System.nanoTime() - lastProgress > 2_000_000_000L) {
                lastProgress = System.nanoTime();
                Boolean cancel = jdbc.queryForObject(ReplaySql.PROGRESS, Boolean.class, step, org, id);
                if (Boolean.TRUE.equals(cancel)) {
                    throw new Cancelled();
                }
            }
        }
        result.minutes = step;
        result.anomalies = engine.anomalies();
        result.incidents = engine.incidents();
        return result;
    }

    private List<Detected> detect(List<Built> all, String sensitivity, Map<UUID, ServiceRef> services, Result result) {
        List<Detected> found = new ArrayList<>();
        for (int i = 0; i < all.size(); i += MAX_SERIES_PER_REQUEST) {
            List<Built> chunk = all.subList(i, Math.min(all.size(), i + MAX_SERIES_PER_REQUEST));
            Map<String, SeriesRef> refs = new HashMap<>();
            chunk.forEach(b -> refs.put(b.ref().key(), b.ref()));
            MlClient.DetectResponse response = ml.detect(new MlClient.DetectRequest(
                    chunk.stream().map(Built::series).toList(), settings.evaluationMinutes(), sensitivity));
            if (response == null) {
                continue;
            }
            if (response.skipped() != null) {
                response.skipped().forEach(k -> result.skips.merge(AnomalyDetectionJob.skipCategory(k.reason()), 1,
                        Integer::sum));
            }
            if (response.anomalies() == null) {
                continue;
            }
            for (MlClient.Finding f : response.anomalies()) {
                SeriesRef ref = refs.get(f.key());
                ServiceRef service = ref == null ? null : services.get(ref.serviceId());
                if (service == null) {
                    continue;
                }
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("detector", f.detector());
                evidence.put("spread", f.spread());
                evidence.put("baselinePoints", f.baselinePoints());
                evidence.put("evaluationMinutes", settings.evaluationMinutes());
                evidence.put("sensitivity", sensitivity);
                if (f.seasonalExpected() != null) {
                    evidence.put("usualForTimeOfDay", f.seasonalExpected());
                }
                found.add(new Detected(service.projectId(), service.id(), service.name(), ref.metric(), ref.scope(),
                        f.anomalyType(), f.severity(), f.observed(), f.expected(), f.score(), f.reason(),
                        f.windowStart(), f.windowEnd(), evidence));
            }
        }
        return found;
    }

    private record StoredIncident(Group group, Map<String, Object> analysis) {
    }

    /** Root-cause analysis of each incident found; a failure costs only that incident's analysis. */
    private List<StoredIncident> analyse(UUID org, Scope scope, List<Group> incidents) {
        List<StoredIncident> out = new ArrayList<>();
        OrgAccess system = SignalCollector.systemAccess(org);
        for (Group g : incidents) {
            checkStop();
            Map<String, Object> analysis = new LinkedHashMap<>();
            try {
                Map<UUID, String> services = new LinkedHashMap<>();
                g.anomalies.forEach(a -> services.putIfAbsent(a.serviceId, a.serviceName));
                // Analyse while the problem was visible, as live analysis did at the time: up to the
                // last minute any of its anomalies was seen, not the quiet minutes before it ended.
                Instant lastSeen = g.anomalies.stream().map(a -> a.lastSeenAt).max(Instant::compareTo)
                        .orElse(g.startedAt);
                Instant end = lastSeen.plusSeconds(60).isAfter(scope.to()) ? scope.to() : lastSeen.plusSeconds(60);
                RcaService.PeriodAnalysis result = rca.analyzePeriod(system, services, g.anomalies.stream()
                        .map(a -> new RcaSignals.AnomalyFact(a.metric, a.scope, a.severity, a.reason)).toList(),
                        g.firstWindowStart(), g.startedAt, end);
                analysis.put("period", Map.of("from", result.period().from().toString(),
                        "to", result.period().to().toString()));
                analysis.put("baseline", Map.of("from", result.baseline().from().toString(),
                        "to", result.baseline().to().toString()));
                analysis.put("hypotheses", result.hypotheses().stream().map(RcaService::view).toList());
            } catch (RuntimeException | StackOverflowError e) {
                log.warn("Root-cause analysis of a replayed incident failed: {}", e.toString());
                analysis.put("error", "Root-cause analysis failed for this incident");
            }
            out.add(new StoredIncident(g, analysis));
        }
        return out;
    }

    private void store(UUID org, UUID runId, List<StoredIncident> incidents, List<Tracked> anomalies) {
        for (StoredIncident i : incidents) {
            Group g = i.group();
            jdbc.update(ReplaySql.INSERT_INCIDENT, g.id, runId, org, g.projectId, truncate(g.title(), 300), g.summary(),
                    g.severity(), Timestamp.from(g.startedAt), ts(g.endedAt), json(i.analysis()));
        }
        for (Tracked a : anomalies) {
            jdbc.update(ReplaySql.INSERT_ANOMALY, a.id, runId, org, a.group == null ? null : a.group.id, a.serviceId,
                    a.metric, truncate(a.scope, 300), a.type, a.severity, a.observed, a.expected, a.score, a.reason,
                    Timestamp.from(a.detectedAt), Timestamp.from(a.lastSeenAt), ts(a.windowStart),
                    ts(a.windowEnd), ts(a.endedAt), a.occurrences, json(a.evidence == null ? Map.of() : a.evidence));
        }
    }

    private static void checkStop() {
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Replay interrupted: the server is stopping");
        }
    }

    // ------------------------------------------------------------------------------- helpers

    private List<ServiceRef> services(UUID org, UUID projectId, UUID serviceId, Instant from, Instant to) {
        Timestamp f = Timestamp.from(from);
        Timestamp t = Timestamp.from(to);
        return jdbc.query(ReplaySql.SERVICES, (rs, n) -> new ServiceRef(rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getString("name")),
                org, projectId, projectId, serviceId, serviceId, f, t, f, t);
    }

    private void markStale(UUID org) {
        String ids = held.entrySet().stream().filter(e -> e.getValue().equals(org)).map(e -> e.getKey().toString())
                .collect(Collectors.joining(",", "{", "}"));
        jdbc.update(ReplaySql.MARK_STALE, org, ids, STALE_SECONDS);
    }

    private RunView runOf(UUID org, UUID id) {
        List<RunView> rows = jdbc.query(ReplaySql.GET, (rs, n) -> run(rs), org, id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("REPLAY_NOT_FOUND", "No such replay");
        }
        return rows.get(0);
    }

    private RunView run(ResultSet rs) throws SQLException {
        int total = rs.getInt("minutes_total");
        int done = rs.getInt("minutes_done");
        String status = rs.getString("status");
        double progress = "done".equals(status) ? 1.0 : total <= 0 ? 0 : Math.min(1.0, (double) done / total);
        Summary summary = summary(rs.getString("summary"));
        return new RunView(rs.getObject("id", UUID.class), instant(rs, "period_from"), instant(rs, "period_to"),
                rs.getObject("project_id", UUID.class), rs.getString("project_name"),
                rs.getObject("service_id", UUID.class), rs.getString("service_name"), rs.getString("sensitivity"),
                status, rs.getBoolean("cancel_requested"), done, total, progress, summary, rs.getString("error"),
                instant(rs, "created_at"), instant(rs, "started_at"), instant(rs, "finished_at"),
                rs.getString("created_by_name"));
    }

    private static AnomalyView anomaly(ResultSet rs) throws SQLException {
        return new AnomalyView(rs.getObject("id", UUID.class), rs.getObject("incident_id", UUID.class),
                rs.getObject("service_id", UUID.class), rs.getString("service_name"), rs.getString("metric"),
                rs.getString("scope"), rs.getString("anomaly_type"), rs.getString("severity"),
                (Double) rs.getObject("observed_value"), (Double) rs.getObject("expected_value"), rs.getDouble("score"),
                rs.getString("reason"), instant(rs, "detected_at"), instant(rs, "last_seen_at"),
                instant(rs, "window_start"), instant(rs, "window_end"), instant(rs, "ended_at"),
                rs.getInt("occurrences"));
    }

    private Summary summary(String text) {
        if (text == null || text.isBlank() || "{}".equals(text.trim())) {
            return null;
        }
        try {
            return objectMapper.readValue(text, Summary.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private List<HypothesisView> hypotheses(Map<String, Object> analysis) {
        Object value = analysis.get("hypotheses");
        if (value == null) {
            return List.of();
        }
        return objectMapper.convertValue(value, new TypeReference<List<HypothesisView>>() { });
    }

    private Map<String, Object> parse(String text) {
        try {
            return objectMapper.readValue(text == null ? "{}" : text, new TypeReference<Map<String, Object>>() { });
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private static Period period(Object value) {
        if (value instanceof Map<?, ?> m && m.get("from") != null && m.get("to") != null) {
            return new Period(Instant.parse(m.get("from").toString()), Instant.parse(m.get("to").toString()));
        }
        return null;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Timestamp ts(Instant t) {
        return t == null ? null : Timestamp.from(t);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    /** For tests: whether this instance still holds the run. */
    boolean holds(UUID id) {
        return held.containsKey(id);
    }
}
