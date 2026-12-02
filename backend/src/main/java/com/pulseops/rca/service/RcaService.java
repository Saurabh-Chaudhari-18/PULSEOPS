package com.pulseops.rca.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.rca.service.RcaSignals.AnomalyFact;
import com.pulseops.rca.service.RcaSignals.ServiceSignals;
import com.pulseops.rca.service.RcaSignals.Signals;
import com.pulseops.rca.service.RootCauseRules.Hypothesis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Root-cause analysis of an incident (ADR-027): collect signals for the incident's period and
 * the period before it, rank rule-based hypotheses, find similar resolved incidents, and store
 * the result as the incident's recommendations. Re-run automatically while an automatic
 * incident gains anomalies, or on request.
 */
@Service
public class RcaService {

    private static final Logger log = LoggerFactory.getLogger(RcaService.class);

    static final Duration MIN_PERIOD = Duration.ofMinutes(10);
    static final Duration MAX_PERIOD = Duration.ofHours(6);
    static final Duration MIN_BASELINE = Duration.ofMinutes(30);
    static final Duration LEAD = Duration.ofMinutes(5);
    static final double MIN_SIMILARITY = 0.2;
    static final String NOTE = "Hypotheses are ranked by how much of the telemetry supports them. None is confirmed: "
            + "check the evidence before acting.";

    public record Period(Instant from, Instant to) {
    }

    public record HypothesisView(String code, String title, String summary, double confidence, String confidenceLabel,
                                 String serviceName, List<String> observations, List<String> against,
                                 List<String> steps, List<String> traceIds, String operation, String logMessage,
                                 String dependency, String version, String previousVersion, String commitSha) {
    }

    public record SimilarIncident(UUID incidentId, String title, String severity, String status, Instant resolvedAt,
                                  double similarity, List<String> sharedTerms, String resolutionNotes) {
    }

    public record Analysis(UUID incidentId, Instant analyzedAt, Period period, Period baseline,
                           List<HypothesisView> hypotheses, List<SimilarIncident> similarIncidents, String note) {
    }

    private record IncidentRow(UUID id, UUID projectId, UUID serviceId, String title, String summary, Instant detectedAt,
                               Instant end) {
    }

    private record LinkedAnomaly(UUID serviceId, String serviceName, String metric, String scope, String severity,
                                 String reason, Instant windowStart) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SignalCollector collector;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RcaService(JdbcTemplate jdbc, TransactionTemplate tx, SignalCollector collector, ObjectMapper objectMapper,
                      Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.collector = collector;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // ---------------------------------------------------------------------------- reading

    public Analysis get(OrgAccess access, UUID incidentId) {
        incident(access.organizationId(), incidentId);
        record Row(String kind, String title, String description, double confidence, int rank, String evidence,
                   Instant createdAt) {
        }
        List<Row> rows = jdbc.query(RcaSql.RECOMMENDATIONS, (rs, n) -> new Row(rs.getString("kind"), rs.getString("title"),
                rs.getString("description"), rs.getDouble("confidence"), rs.getInt("rank"), rs.getString("evidence"),
                rs.getTimestamp("created_at").toInstant()), access.organizationId(), incidentId);
        List<HypothesisView> hypotheses = new ArrayList<>();
        List<SimilarIncident> similar = new ArrayList<>();
        Instant analyzedAt = null;
        Period period = null;
        Period baseline = null;
        for (Row r : rows) {
            Map<String, Object> e = parse(r.evidence());
            analyzedAt = analyzedAt == null || r.createdAt().isBefore(analyzedAt) ? r.createdAt() : analyzedAt;
            if (period == null) {
                period = period(e.get("period"));
                baseline = period(e.get("baseline"));
            }
            if ("root_cause_hypothesis".equals(r.kind())) {
                @SuppressWarnings("unchecked")
                Map<String, Object> ev = e.get("evidence") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
                hypotheses.add(new HypothesisView(str(e.get("code")), r.title(), r.description(), r.confidence(),
                        label(r.confidence()), str(e.get("serviceName")), strings(e.get("observations")),
                        strings(e.get("against")), strings(e.get("steps")), strings(ev.get("traceIds")),
                        str(ev.get("operation")), str(ev.get("logMessage")), str(ev.get("dependency")),
                        str(ev.get("version")), str(ev.get("previousVersion")), str(ev.get("commitSha"))));
            } else if ("historical_match".equals(r.kind())) {
                similar.add(new SimilarIncident(uuid(e.get("incidentId")), r.title(), str(e.get("severity")),
                        str(e.get("status")), instant(e.get("resolvedAt")), r.confidence(), strings(e.get("sharedTerms")),
                        r.description().isBlank() ? null : r.description()));
            }
        }
        return new Analysis(incidentId, analyzedAt, period, baseline, hypotheses, similar, NOTE);
    }

    // ---------------------------------------------------------------------------- analysis

    /** Analyse now and replace the stored result. {@code actorId} is null for automatic runs. */
    public Analysis analyze(OrgAccess access, UUID incidentId, UUID actorId) {
        UUID org = access.organizationId();
        IncidentRow incident = incident(org, incidentId);
        List<LinkedAnomaly> anomalies = jdbc.query(RcaSql.ANOMALIES, (rs, n) -> new LinkedAnomaly(
                rs.getObject("service_id", UUID.class), rs.getString("service_name"), rs.getString("metric"),
                rs.getString("scope"), rs.getString("severity"), rs.getString("reason"),
                rs.getTimestamp("window_start").toInstant()), org, incidentId);

        Instant now = clock.instant();
        Instant firstWindow = anomalies.stream().map(LinkedAnomaly::windowStart).min(Comparator.naturalOrder())
                .orElse(null);
        Instant end = incident.end() == null || incident.end().isAfter(now) ? now : incident.end();

        Map<UUID, String> services = new LinkedHashMap<>();
        anomalies.forEach(a -> services.putIfAbsent(a.serviceId(), a.serviceName()));
        if (incident.serviceId() != null && !services.containsKey(incident.serviceId())) {
            List<String> names = jdbc.queryForList(RcaSql.SERVICE_NAME, String.class, org, incident.serviceId());
            if (!names.isEmpty()) {
                services.put(incident.serviceId(), names.get(0));
            }
        }
        if (services.isEmpty()) {
            jdbc.query(RcaSql.PROJECT_SERVICES, rs -> {
                services.put(rs.getObject("id", UUID.class), rs.getString("name"));
            }, org, incident.projectId());
        }
        PeriodAnalysis result = analyzePeriod(access, services, anomalies.stream()
                .map(a -> new AnomalyFact(a.metric(), a.scope(), a.severity(), a.reason())).toList(),
                firstWindow, incident.detectedAt(), end);
        List<Hypothesis> hypotheses = result.hypotheses();
        Period period = result.period();
        Period baseline = result.baseline();
        History history = similar(org, incident, anomalies, hypotheses);
        store(org, incidentId, actorId, hypotheses, history, period, baseline);
        return get(access, incidentId);
    }

    /** Hypotheses for a period and the baseline they were compared with. */
    public record PeriodAnalysis(Period period, Period baseline, List<Hypothesis> hypotheses) {
    }

    /**
     * The analysis itself, for any period: from a little before the first anomaly's window (or 15
     * minutes before {@code detectedAt} when there is none) to {@code end}, compared with the period
     * before it. Incidents use it, and so does replay (ADR-038), which has no incident to store into.
     */
    public PeriodAnalysis analyzePeriod(OrgAccess access, Map<UUID, String> services, List<AnomalyFact> anomalies,
                                        Instant firstWindowStart, Instant detectedAt, Instant end) {
        Instant start = firstWindowStart != null ? firstWindowStart.minus(LEAD) : detectedAt.minus(Duration.ofMinutes(15));
        if (Duration.between(start, end).compareTo(MAX_PERIOD) > 0) {
            end = start.plus(MAX_PERIOD);
        }
        if (Duration.between(start, end).compareTo(MIN_PERIOD) < 0) {
            start = end.minus(MIN_PERIOD);
        }
        Duration length = Duration.between(start, end);
        Duration baseLength = length.compareTo(MIN_BASELINE) < 0 ? MIN_BASELINE
                : length.compareTo(MAX_PERIOD) > 0 ? MAX_PERIOD : length;
        Instant baselineFrom = start.minus(baseLength);
        List<ServiceSignals> collected = new ArrayList<>();
        for (Map.Entry<UUID, String> s : services.entrySet()) {
            collected.add(collector.collect(access, s.getKey(), s.getValue(), baselineFrom, start, end));
        }
        List<Hypothesis> hypotheses = RootCauseRules.evaluate(new Signals(start, end, baselineFrom, anomalies, collected));
        return new PeriodAnalysis(new Period(start, end), new Period(baselineFrom, start), hypotheses);
    }

    /** How a hypothesis is shown; the same fields as a stored analysis. */
    public static HypothesisView view(Hypothesis h) {
        Map<String, Object> ev = h.evidence() == null ? Map.of() : h.evidence();
        return new HypothesisView(h.code(), h.title(), h.summary(), h.confidence(), label(h.confidence()),
                h.serviceName(), h.observations(), h.against(), h.steps(), strings(ev.get("traceIds")),
                str(ev.get("operation")), str(ev.get("logMessage")), str(ev.get("dependency")), str(ev.get("version")),
                str(ev.get("previousVersion")), str(ev.get("commitSha")));
    }

    /** Called by the detection job: analyse active incidents whose analysis is missing or outdated. */
    public int refreshStale(UUID orgId) {
        int done = 0;
        for (UUID id : jdbc.queryForList(RcaSql.STALE, UUID.class, orgId)) {
            try {
                analyze(SignalCollector.systemAccess(orgId), id, null);
                done++;
            } catch (RuntimeException e) {
                log.warn("Root-cause analysis of incident {} failed: {}", id, e.toString());
            }
        }
        return done;
    }

    /** Similar past incidents and what is known about each of them. */
    private record History(List<TfIdf.Match> matches, Map<String, Map<String, Object>> meta) {
    }

    private History similar(UUID org, IncidentRow incident, List<LinkedAnomaly> anomalies,
                                      List<Hypothesis> hypotheses) {
        StringBuilder query = new StringBuilder();
        query.append(incident.title()).append(' ').append(Objects.toString(incident.summary(), ""));
        anomalies.forEach(a -> query.append(' ').append(a.metric()).append(' ').append(a.scope()).append(' ')
                .append(a.serviceName()));
        for (Hypothesis h : hypotheses) {
            if (h.confidence() >= 0.4) {
                query.append(' ').append(h.title()).append(' ').append(h.code());
                h.evidence().values().stream().filter(v -> v instanceof String).forEach(v -> query.append(' ').append(v));
            }
        }
        Map<String, String> documents = new LinkedHashMap<>();
        Map<String, Map<String, Object>> meta = new LinkedHashMap<>();
        jdbc.query(RcaSql.HISTORY, rs -> {
            String id = rs.getObject("id", UUID.class).toString();
            documents.put(id, rs.getString("document"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", rs.getString("title"));
            m.put("severity", rs.getString("severity"));
            m.put("status", rs.getString("status"));
            Timestamp resolved = rs.getTimestamp("resolved_at");
            m.put("resolvedAt", resolved == null ? null : resolved.toInstant().toString());
            m.put("notes", rs.getString("resolution_notes"));
            meta.put(id, m);
        }, org, incident.id());
        return new History(TfIdf.rank(query.toString(), documents, MIN_SIMILARITY, 3), meta);
    }

    private void store(UUID org, UUID incidentId, UUID actorId, List<Hypothesis> hypotheses, History history,
                       Period period, Period baseline) {
        Map<String, Map<String, Object>> meta = history.meta();
        List<TfIdf.Match> matches = history.matches();
        Map<String, Object> periods = Map.of(
                "period", Map.of("from", period.from().toString(), "to", period.to().toString()),
                "baseline", Map.of("from", baseline.from().toString(), "to", baseline.to().toString()));
        tx.executeWithoutResult(status -> {
            List<String> previous = jdbc.queryForList(RcaSql.PREVIOUS_TOP, String.class, org, incidentId);
            jdbc.update(RcaSql.DELETE_GENERATED, org, incidentId);
            int rank = 0;
            for (Hypothesis h : hypotheses) {
                Map<String, Object> e = new LinkedHashMap<>(periods);
                e.put("code", h.code());
                e.put("serviceName", h.serviceName());
                e.put("observations", h.observations());
                e.put("against", h.against());
                e.put("steps", h.steps());
                e.put("evidence", h.evidence());
                jdbc.update(RcaSql.INSERT, org, incidentId, "root_cause_hypothesis", h.title(), h.summary(),
                        h.confidence(), rank++, json(e));
            }
            rank = 0;
            for (TfIdf.Match m : matches) {
                Map<String, Object> info = meta.getOrDefault(m.id(), Map.of());
                Map<String, Object> e = new LinkedHashMap<>(periods);
                e.put("incidentId", m.id());
                e.put("severity", info.get("severity"));
                e.put("status", info.get("status"));
                e.put("resolvedAt", info.get("resolvedAt"));
                e.put("sharedTerms", m.sharedTerms());
                jdbc.update(RcaSql.INSERT, org, incidentId, "historical_match", Objects.toString(info.get("title"), "Incident"),
                        Objects.toString(info.get("notes"), ""), m.similarity(), rank++, json(e));
            }
            Hypothesis top = hypotheses.get(0);
            if (previous.isEmpty() || !Objects.equals(previous.get(0), top.code())) {
                jdbc.update(RcaSql.EVENT, org, incidentId, "recommendation_added", actorId,
                        previous.isEmpty() ? null : previous.get(0), top.code(),
                        json(Map.of("title", top.title(), "confidence", top.confidence(), "similarIncidents", matches.size())));
            }
        });
    }

    // ---------------------------------------------------------------------------- helpers

    private IncidentRow incident(UUID org, UUID incidentId) {
        List<IncidentRow> rows = jdbc.query(RcaSql.INCIDENT, (rs, n) -> {
            Timestamp closed = rs.getTimestamp("closed_at");
            Timestamp resolved = rs.getTimestamp("resolved_at");
            Instant end = closed != null ? closed.toInstant() : resolved != null ? resolved.toInstant() : null;
            return new IncidentRow(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                    rs.getObject("service_id", UUID.class), rs.getString("title"), rs.getString("summary"),
                    rs.getTimestamp("detected_at").toInstant(), end);
        }, org, incidentId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("INCIDENT_NOT_FOUND", "No such incident");
        }
        return rows.get(0);
    }

    static String label(double confidence) {
        return confidence >= 0.7 ? "likely" : confidence >= 0.45 ? "possible" : "weak";
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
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

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static List<String> strings(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().filter(Objects::nonNull).map(Object::toString).toList();
        }
        return List.of();
    }

    private static UUID uuid(Object value) {
        try {
            return value == null ? null : UUID.fromString(value.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant instant(Object value) {
        try {
            return value == null ? null : Instant.parse(value.toString());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
