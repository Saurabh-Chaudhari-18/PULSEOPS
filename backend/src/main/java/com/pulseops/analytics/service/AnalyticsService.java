package com.pulseops.analytics.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.monitoring.service.ApiMonitoringService;
import com.pulseops.monitoring.service.MonitoringViews.OrganizationOverview;
import com.pulseops.monitoring.service.MonitoringViews.ServiceOverview;
import com.pulseops.monitoring.service.TimeWindow;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Incident, anomaly, alert and reliability statistics over a period (Phase 16). */
@Service
public class AnalyticsService {

    public record Durations(Double averageSeconds, Double medianSeconds, long count) {
    }

    public record SeverityCounts(long critical, long high, long medium, long low) {
    }

    public record IncidentPoint(Instant time, long opened, long resolved) {
    }

    public record ServiceCount(UUID serviceId, String serviceName, long incidents) {
    }

    public record MetricCount(String metric, long total, long serious) {
    }

    public record CauseCount(String code, String title, long incidents) {
    }

    public record RuleCount(UUID ruleId, String ruleName, String severity, long fired, Double averageDurationSeconds) {
    }

    public record IncidentAnalytics(Instant from, Instant to, int stepSeconds, long opened, long automatic,
                                    long resolved, long activeNow, SeverityCounts bySeverity,
                                    Durations timeToAcknowledge, Durations timeToResolve, List<IncidentPoint> series,
                                    List<ServiceCount> services, List<MetricCount> anomalies, List<CauseCount> causes,
                                    List<RuleCount> alerts) {
    }

    public record ServiceReliability(UUID serviceId, String serviceName, String projectName, long requests,
                                     Double availability, Double errorRate, Double p95Ms, long incidents,
                                     long anomalies) {
    }

    public record Reliability(Instant from, Instant to, List<ServiceReliability> services) {
    }

    private final JdbcTemplate jdbc;
    private final ApiMonitoringService api;

    public AnalyticsService(JdbcTemplate jdbc, ApiMonitoringService api) {
        this.jdbc = jdbc;
        this.api = api;
    }

    @Transactional(readOnly = true)
    public IncidentAnalytics incidents(OrgAccess access, TimeWindow window) {
        UUID org = access.organizationId();
        Timestamp from = Timestamp.from(window.from());
        Timestamp to = Timestamp.from(window.to());
        IncidentAnalytics base = jdbc.queryForObject(AnalyticsSql.INCIDENT_STATS, (rs, n) -> new IncidentAnalytics(
                window.from(), window.to(), window.stepSeconds(), rs.getLong("opened"), rs.getLong("automatic"),
                rs.getLong("resolved"), 0, new SeverityCounts(rs.getLong("critical"), rs.getLong("high"),
                        rs.getLong("medium"), rs.getLong("low")),
                new Durations(num(rs, "mtta_avg"), num(rs, "mtta_median"), rs.getLong("acknowledged")),
                new Durations(num(rs, "mttr_avg"), num(rs, "mttr_median"), rs.getLong("resolved")),
                List.of(), List.of(), List.of(), List.of(), List.of()), org, from, to);
        Long active = jdbc.queryForObject(AnalyticsSql.ACTIVE_NOW, Long.class, org);

        Map<Instant, long[]> byStep = new HashMap<>();
        int step = window.stepSeconds();
        jdbc.query(AnalyticsSql.INCIDENT_SERIES, rs -> {
            byStep.put(rs.getTimestamp("t").toInstant(), new long[]{rs.getLong("opened"), rs.getLong("resolved")});
        }, step, step, org, from, to, step, step, org, from, to);
        List<IncidentPoint> series = new ArrayList<>();
        for (Instant t : window.points()) {
            long[] c = byStep.getOrDefault(t, new long[2]);
            series.add(new IncidentPoint(t, c[0], c[1]));
        }
        List<ServiceCount> services = jdbc.query(AnalyticsSql.SERVICES_BY_INCIDENTS, (rs, n) -> new ServiceCount(
                rs.getObject("id", UUID.class), rs.getString("name"), rs.getLong("incidents")), org, from, to);
        List<MetricCount> anomalies = jdbc.query(AnalyticsSql.ANOMALIES_BY_METRIC, (rs, n) -> new MetricCount(
                rs.getString("metric"), rs.getLong("total"), rs.getLong("serious")), org, from, to);
        List<CauseCount> causes = jdbc.query(AnalyticsSql.LEADING_CAUSES, (rs, n) -> new CauseCount(rs.getString("code"),
                rs.getString("title"), rs.getLong("incidents")), org, from, to);
        List<RuleCount> alerts = jdbc.query(AnalyticsSql.ALERTS_BY_RULE, (rs, n) -> new RuleCount(
                rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("severity"), rs.getLong("fired"),
                num(rs, "avg_duration")), org, from, to);
        return new IncidentAnalytics(base.from(), base.to(), step, base.opened(), base.automatic(), base.resolved(),
                active == null ? 0 : active, base.bySeverity(), base.timeToAcknowledge(), base.timeToResolve(), series,
                services, anomalies, causes, alerts);
    }

    /** Availability (share of requests not answered 5xx), errors, p95 and incident involvement per service. */
    @Transactional(readOnly = true)
    public Reliability reliability(OrgAccess access, TimeWindow window, UUID projectId) {
        OrganizationOverview overview = api.overview(access, window, projectId);
        Timestamp from = Timestamp.from(window.from());
        Timestamp to = Timestamp.from(window.to());
        Map<UUID, Long> incidents = new HashMap<>();
        jdbc.query(AnalyticsSql.SERVICES_BY_INCIDENTS, rs -> {
            incidents.put(rs.getObject("id", UUID.class), rs.getLong("incidents"));
        }, access.organizationId(), from, to);
        Map<UUID, Long> anomalies = new HashMap<>();
        jdbc.query(AnalyticsSql.ANOMALIES_BY_SERVICE, rs -> {
            anomalies.put(rs.getObject("service_id", UUID.class), rs.getLong("total"));
        }, access.organizationId(), from, to);
        List<ServiceReliability> rows = new ArrayList<>();
        for (ServiceOverview s : overview.allServices()) {
            Double availability = s.requests() == 0 || s.errorRate() == null ? null : 1 - s.errorRate();
            rows.add(new ServiceReliability(s.serviceId(), s.serviceName(), s.projectName(), s.requests(), availability,
                    s.errorRate(), s.p95Ms(), incidents.getOrDefault(s.serviceId(), 0L),
                    anomalies.getOrDefault(s.serviceId(), 0L)));
        }
        rows.sort((a, b) -> {
            double av = a.availability() == null ? 2 : a.availability();
            double bv = b.availability() == null ? 2 : b.availability();
            int c = Double.compare(av, bv);
            return c != 0 ? c : Long.compare(b.incidents(), a.incidents());
        });
        return new Reliability(window.from(), window.to(), List.copyOf(rows));
    }

    private static Double num(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : Math.round(v * 10) / 10.0;
    }
}
