package com.pulseops.errors.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.pulseops.audit.service.AuditService;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.errors.service.ErrorGrouping.Grouping;
import com.pulseops.processing.model.IngestBatch;
import com.pulseops.processing.model.LogRecordData;
import com.pulseops.processing.model.TelemetryEvent;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Error tracking (ADR-036): error log lines grouped into issues that people resolve, ignore and
 * assign. Occurrences are counted per hour, so lists and trends never read raw logs.
 */
@Service
public class ErrorIssueService {

    static final Duration DEFAULT_RANGE = Duration.ofHours(24);
    static final Duration MAX_RANGE = Duration.ofDays(31);
    static final int TREND_PARTS = 24;
    static final int MAX_LIMIT = 100;
    static final int OCCURRENCE_LIMIT = 20;
    static final int MAX_QUERY = 200;
    static final List<String> STATUSES = List.of("unresolved", "resolved", "ignored");

    public record IssueSummary(UUID id, UUID serviceId, String serviceName, UUID projectId, String projectName,
                               String kind, String exceptionType, String title, String culprit, String status,
                               long occurrences, long events, Instant firstSeenAt, Instant lastSeenAt,
                               String firstVersion, String lastVersion, Instant resolvedAt, Instant regressedAt,
                               int regressions, boolean isNew, UUID assigneeId, String assigneeName, List<Long> trend) {
    }

    public record Totals(long unresolved, long newIssues, long regressed, long events) {
    }

    public record IssueList(Instant from, Instant to, Totals totals, List<IssueSummary> issues, long total, int page,
                            int size) {
    }

    public record Occurrence(Instant time, String level, String message, String logger, String traceId,
                             String spanId) {
    }

    public record Point(Instant t, long occurrences) {
    }

    public record IssueDetail(IssueSummary issue, String fingerprint, String sampleMessage, String sampleStackTrace,
                              String sampleTraceId, UUID resolvedBy, String resolvedByName, Instant from, Instant to,
                              List<Point> series, List<Occurrence> occurrences) {
    }

    public record IssueUpdate(String status, UUID assigneeId, Boolean unassign) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;

    public ErrorIssueService(JdbcTemplate jdbc, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    // -------------------------------------------------------------------------- recording

    /** One issue's occurrences within a batch. */
    record Bucketed(Grouping grouping, long count, Instant first, Instant last, String traceId,
                    Map<Instant, Long> perHour) {
    }

    /**
     * Groups a batch's error lines (log records, exceptions on spans, REST error events) by issue.
     * Pure, so grouping is unit-tested without a database.
     */
    static Map<String, Bucketed> group(IngestBatch batch, List<TelemetryEvent> errorEvents) {
        Map<String, Bucketed> out = new LinkedHashMap<>();
        for (LogRecordData l : batch.logs()) {
            Grouping g = ErrorGrouping.of(l);
            if (g != null) {
                add(out, g, l.occurredAt(), l.traceId());
            }
        }
        for (TelemetryEvent e : errorEvents) {
            add(out, ErrorGrouping.of(e), e.occurredAt(), e.traceId());
        }
        return out;
    }

    private static void add(Map<String, Bucketed> out, Grouping g, Instant at, String traceId) {
        Bucketed b = out.get(g.fingerprint());
        Instant hour = at.truncatedTo(ChronoUnit.HOURS);
        if (b == null) {
            Map<Instant, Long> hours = new HashMap<>();
            hours.put(hour, 1L);
            out.put(g.fingerprint(), new Bucketed(g, 1, at, at, traceId, hours));
            return;
        }
        b.perHour().merge(hour, 1L, Long::sum);
        boolean newer = at.isAfter(b.last());
        out.put(g.fingerprint(), new Bucketed(newer ? g : b.grouping(), b.count() + 1,
                at.isBefore(b.first()) ? at : b.first(), newer ? at : b.last(),
                newer && traceId != null ? traceId : b.traceId(), b.perHour()));
    }

    /** Records a stored batch's errors. Runs in the batch's tenant context, in its own transaction. */
    public void record(IngestBatch batch, List<TelemetryEvent> errorEvents) {
        Map<String, Bucketed> issues = group(batch, errorEvents);
        String version = batch.release() == null ? null : truncate(batch.release().version(), 128);
        for (Bucketed b : issues.values()) {
            Grouping g = b.grouping();
            UUID id = jdbc.queryForObject(ErrorSql.UPSERT_ISSUE, UUID.class, batch.organizationId(), batch.projectId(),
                    batch.serviceId(), g.fingerprint(), g.kind(), g.exceptionType(), g.title(), g.culprit(),
                    truncate(g.message(), 4000), truncate(g.stackTrace(), 16_000), b.traceId(), b.count(),
                    Timestamp.from(b.first()), Timestamp.from(b.last()), version, version);
            for (Map.Entry<Instant, Long> h : b.perHour().entrySet()) {
                jdbc.update(ErrorSql.ADD_COUNT, batch.organizationId(), id, Timestamp.from(h.getKey()), h.getValue());
            }
        }
    }

    // ----------------------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    public IssueList list(OrgAccess access, String fromText, String toText, UUID serviceId, UUID projectId,
                          String status, String query, String sort, Integer page, Integer size) {
        Instant[] range = range(fromText, toText);
        Instant from = range[0];
        Instant to = range[1];
        String statuses = statuses(status);
        String q = query == null || query.isBlank() ? null : query.trim();
        if (q != null && q.length() > MAX_QUERY) {
            throw ApiException.badRequest("QUERY_TOO_LONG", "Search text may be at most 200 characters");
        }
        String pattern = q == null ? null : "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String order = sort == null ? "last_seen" : sort.trim().toLowerCase(Locale.ROOT);
        if (!List.of("last_seen", "events", "first_seen").contains(order)) {
            throw ApiException.badRequest("INVALID_SORT", "sort must be last_seen, events or first_seen");
        }
        int limit = size == null ? 50 : Math.max(1, Math.min(MAX_LIMIT, size));
        int p = page == null ? 0 : Math.max(0, page);
        UUID org = access.organizationId();
        Timestamp f = Timestamp.from(from);
        Timestamp t = Timestamp.from(to);
        long[] total = {0};
        List<IssueSummary> issues = jdbc.query(ErrorSql.LIST, (rs, n) -> {
            total[0] = rs.getLong("total");
            return summary(rs, rs.getLong("events"), from, List.of());
        }, org, f, t, serviceId, serviceId, projectId, projectId, statuses, q, pattern, pattern, pattern, order, order,
                limit, (long) p * limit);
        issues = withTrends(org, issues, from, to);
        Totals totals = jdbc.query(ErrorSql.SUMMARY, rs -> {
            rs.next();
            return new Totals(rs.getLong("unresolved"), rs.getLong("new_issues"), rs.getLong("regressed"),
                    rs.getLong("events"));
        }, org, f, t, f, serviceId, serviceId, projectId, projectId);
        return new IssueList(from, to, totals, issues, total[0], p, limit);
    }

    private List<IssueSummary> withTrends(UUID org, List<IssueSummary> issues, Instant from, Instant to) {
        if (issues.isEmpty()) {
            return issues;
        }
        String ids = issues.stream().map(i -> i.id().toString()).collect(Collectors.joining(","));
        Map<UUID, long[]> trends = new HashMap<>();
        jdbc.query(ErrorSql.TRENDS, rs -> {
            int part = rs.getInt("part");
            if (part >= 1 && part <= TREND_PARTS) {
                trends.computeIfAbsent(rs.getObject("issue_id", UUID.class), k -> new long[TREND_PARTS])[part - 1]
                        += rs.getLong("n");
            }
        }, (double) from.getEpochSecond(), (double) to.getEpochSecond(), TREND_PARTS, org, ids, Timestamp.from(from),
                Timestamp.from(to));
        List<IssueSummary> out = new ArrayList<>(issues.size());
        for (IssueSummary i : issues) {
            long[] t = trends.getOrDefault(i.id(), new long[TREND_PARTS]);
            List<Long> trend = java.util.Arrays.stream(t).boxed().toList();
            out.add(new IssueSummary(i.id(), i.serviceId(), i.serviceName(), i.projectId(), i.projectName(), i.kind(),
                    i.exceptionType(), i.title(), i.culprit(), i.status(), i.occurrences(), i.events(), i.firstSeenAt(),
                    i.lastSeenAt(), i.firstVersion(), i.lastVersion(), i.resolvedAt(), i.regressedAt(), i.regressions(),
                    i.isNew(), i.assigneeId(), i.assigneeName(), trend));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public IssueDetail get(OrgAccess access, UUID id, String fromText, String toText) {
        Instant[] range = fromText == null && toText == null ? defaultDetailRange() : range(fromText, toText);
        UUID org = access.organizationId();
        record Extra(String fingerprint, String message, String stack, String trace, UUID resolvedBy, String byName) {
        }
        List<Object[]> rows = jdbc.query(ErrorSql.GET, (rs, n) -> new Object[]{
                summary(rs, 0, range[0], List.of()),
                new Extra(rs.getString("fingerprint"), rs.getString("sample_message"), rs.getString("sample_stacktrace"),
                        rs.getString("sample_trace_id"), rs.getObject("resolved_by", UUID.class),
                        rs.getString("resolved_by_name"))}, org, id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("ISSUE_NOT_FOUND", "No such error issue");
        }
        IssueSummary s = (IssueSummary) rows.get(0)[0];
        Extra x = (Extra) rows.get(0)[1];
        Map<Instant, Long> byHour = new HashMap<>();
        jdbc.query(ErrorSql.SERIES, rs -> {
            byHour.put(rs.getTimestamp("bucket_start").toInstant(), rs.getLong("occurrences"));
        }, org, id, Timestamp.from(range[0]), Timestamp.from(range[1]));
        List<Point> series = new ArrayList<>();
        long events = 0;
        for (Instant t = range[0].truncatedTo(ChronoUnit.HOURS); t.isBefore(range[1]); t = t.plus(Duration.ofHours(1))) {
            long n = byHour.getOrDefault(t, 0L);
            events += n;
            series.add(new Point(t, n));
        }
        List<Occurrence> occurrences = jdbc.query(ErrorSql.OCCURRENCES, (rs, n) -> new Occurrence(
                rs.getTimestamp("occurred_at").toInstant(), rs.getString("level"), rs.getString("message"),
                rs.getString("logger"), rs.getString("trace_id"), rs.getString("span_id")), org, s.serviceId(),
                x.fingerprint(), OCCURRENCE_LIMIT);
        IssueSummary withEvents = new IssueSummary(s.id(), s.serviceId(), s.serviceName(), s.projectId(),
                s.projectName(), s.kind(), s.exceptionType(), s.title(), s.culprit(), s.status(), s.occurrences(),
                events, s.firstSeenAt(), s.lastSeenAt(), s.firstVersion(), s.lastVersion(), s.resolvedAt(),
                s.regressedAt(), s.regressions(), s.isNew(), s.assigneeId(), s.assigneeName(), List.of());
        return new IssueDetail(withEvents, x.fingerprint(), x.message(), x.stack(), x.trace(), x.resolvedBy(),
                x.byName(), range[0], range[1], series, occurrences);
    }

    // ----------------------------------------------------------------------------- changes

    @Transactional
    public IssueDetail update(OrgAccess access, UUID id, IssueUpdate update) {
        UUID org = access.organizationId();
        IssueDetail current = get(access, id, null, null);
        IssueSummary s = current.issue();
        String status = s.status();
        if (update != null && update.status() != null) {
            status = update.status().trim().toLowerCase(Locale.ROOT);
            if (!STATUSES.contains(status)) {
                throw ApiException.badRequest("INVALID_STATUS", "status must be unresolved, resolved or ignored");
            }
        }
        boolean resolving = "resolved".equals(status) && !"resolved".equals(s.status());
        Instant resolvedAt = "resolved".equals(status) ? (resolving ? clock.instant() : s.resolvedAt()) : null;
        UUID resolvedBy = "resolved".equals(status) ? (resolving ? access.userId() : current.resolvedBy()) : null;
        UUID assignee = s.assigneeId();
        if (update != null && Boolean.TRUE.equals(update.unassign())) {
            assignee = null;
        } else if (update != null && update.assigneeId() != null) {
            assignee = update.assigneeId();
            Long members = jdbc.queryForObject(ErrorSql.ACTIVE_MEMBER, Long.class, org, assignee);
            if (members == null || members == 0) {
                throw ApiException.badRequest("ASSIGNEE_NOT_MEMBER", "The assignee must be an active member");
            }
        }
        jdbc.update(ErrorSql.UPDATE, status, resolvedAt == null ? null : Timestamp.from(resolvedAt), resolvedBy,
                assignee, org, id);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("status", status);
        details.put("previousStatus", s.status());
        if (assignee != null) {
            details.put("assigneeId", assignee.toString());
        }
        audit.record(access.userId(), "error_issue.updated", "error_issue", id, details);
        return get(access, id, null, null);
    }

    // ----------------------------------------------------------------------------- helpers

    private static IssueSummary summary(ResultSet rs, long events, Instant from, List<Long> trend) throws SQLException {
        Instant first = rs.getTimestamp("first_seen_at").toInstant();
        return new IssueSummary(rs.getObject("id", UUID.class), rs.getObject("service_id", UUID.class),
                rs.getString("service_name"), rs.getObject("project_id", UUID.class), rs.getString("project_name"),
                rs.getString("kind"), rs.getString("exception_type"), rs.getString("title"), rs.getString("culprit"),
                rs.getString("status"), rs.getLong("occurrences"), events, first,
                rs.getTimestamp("last_seen_at").toInstant(), rs.getString("first_version"), rs.getString("last_version"),
                instant(rs, "resolved_at"), instant(rs, "regressed_at"), rs.getInt("regressions"), !first.isBefore(from),
                rs.getObject("assignee_id", UUID.class), rs.getString("assignee_name"), trend);
    }

    private Instant[] range(String fromText, String toText) {
        Instant now = clock.instant();
        Instant to = toText == null || toText.isBlank() ? now : parse("to", toText);
        Instant from = fromText == null || fromText.isBlank() ? to.minus(DEFAULT_RANGE) : parse("from", fromText);
        if (!from.isBefore(to)) {
            throw ApiException.badRequest("INVALID_TIME_RANGE", "'from' must be before 'to'");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw ApiException.badRequest("INVALID_TIME_RANGE", "The time range cannot exceed 31 days");
        }
        // Counts are hourly: widen to whole hours so a range never cuts an hour in half.
        Instant f = from.truncatedTo(ChronoUnit.HOURS);
        Instant t = to.truncatedTo(ChronoUnit.HOURS);
        return new Instant[]{f, t.isBefore(to) ? t.plus(Duration.ofHours(1)) : t};
    }

    private Instant[] defaultDetailRange() {
        Instant end = clock.instant().truncatedTo(ChronoUnit.HOURS).plus(Duration.ofHours(1));
        return new Instant[]{end.minus(Duration.ofDays(7)), end};
    }

    private static Instant parse(String name, String text) {
        try {
            return Instant.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("INVALID_TIME_RANGE", "'" + name + "' must be an ISO-8601 instant");
        }
    }

    static String statuses(String status) {
        String s = status == null || status.isBlank() ? "unresolved" : status.trim().toLowerCase(Locale.ROOT);
        if (s.equals("all")) {
            return String.join(",", STATUSES);
        }
        if (!STATUSES.contains(s)) {
            throw ApiException.badRequest("INVALID_STATUS", "status must be unresolved, resolved, ignored or all");
        }
        return s;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
