package com.pulseops.deployment.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import com.pulseops.audit.service.AuditService;
import com.pulseops.common.error.ApiError;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.error.ValidationFailedException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.processing.model.ServiceRelease;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which version of each service runs since when (ADR-031).
 *
 * <p>Versions are <b>detected</b> from OpenTelemetry's {@code service.version}, <b>announced</b>
 * by CI/CD pipelines with an integration key, or <b>recorded</b> by a person. A detected
 * version counts as a new deployment when it was never seen before, or when it comes back
 * after an hour's absence while another version is current (a rollback). Old and new versions
 * reporting side by side during a rolling update do not create extra deployments.
 */
@Service
public class DeploymentService {

    /** How often a running version's last-seen time is refreshed (per backend instance). */
    public static final Duration TOUCH_INTERVAL = Duration.ofMinutes(5);
    /** Absence after which a non-current version that reappears counts as deployed again. */
    public static final Duration REAPPEAR_GAP = Duration.ofHours(1);
    /** How long an announced deployment waits to be matched by telemetry from its version. */
    public static final Duration ANNOUNCED_MATCH = Duration.ofHours(24);
    public static final int MAX_DESCRIPTION = 1000;
    public static final int MAX_LIST = 500;
    static final Duration MAX_PAST = Duration.ofDays(30);
    static final Duration MAX_FUTURE = Duration.ofMinutes(5);
    static final Duration DEFAULT_RANGE = Duration.ofDays(30);
    static final Duration MAX_RANGE = Duration.ofDays(400);
    private static final int TOUCH_CACHE_LIMIT = 10_000;

    public enum Source {
        DETECTED, API, MANUAL;

        String db() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record DeploymentView(UUID id, UUID serviceId, String serviceName, UUID projectId, String version,
                                 String previousVersion, String environment, String source, String description,
                                 String commitSha, Instant deployedAt, Instant lastSeenAt, Instant createdAt) {
    }

    public record DeploymentList(Instant from, Instant to, List<DeploymentView> deployments) {
    }

    /** What a person or a pipeline sends. Only {@code version} is required. */
    public record DeploymentInput(String version, String environment, String description, String commitSha,
                                  String deployedAt) {
    }

    /** The newest deployment of a service or of one version of it. */
    record Known(UUID id, String version, Instant deployedAt, Instant lastSeenAt) {
    }

    enum Action { INSERT, TOUCH }

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;
    private final ConcurrentMap<String, Instant> touched = new ConcurrentHashMap<>();

    public DeploymentService(JdbcTemplate jdbc, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ detection (processing)

    /**
     * Notes that {@code release} of a service sent telemetry at {@code seenAt}. Called by the
     * telemetry processor inside the batch's transaction and tenant context; cheap when the
     * version was noted in the last few minutes.
     */
    public void observe(UUID orgId, UUID projectId, UUID serviceId, ServiceRelease release, Instant seenAt) {
        if (release == null || release.version() == null) {
            return;
        }
        String key = serviceId + "|" + release.version();
        Instant last = touched.get(key);
        if (last != null && seenAt.isBefore(last.plus(TOUCH_INTERVAL))) {
            return;
        }
        jdbc.query(DeploymentSql.LOCK_SERVICE, rs -> { }, serviceId.toString());
        Known ofService = first(jdbc.query(DeploymentSql.LATEST_OF_SERVICE, DeploymentService::known, orgId, serviceId));
        Known ofVersion = first(jdbc.query(DeploymentSql.LATEST_OF_VERSION, DeploymentService::known, orgId, serviceId,
                release.version()));
        Timestamp seen = Timestamp.from(seenAt);
        if (decide(ofService, ofVersion, seenAt) == Action.TOUCH) {
            jdbc.update(DeploymentSql.TOUCH, seen, seen, release.environment(), release.commitSha(), ofVersion.id(),
                    orgId);
        } else {
            jdbc.queryForObject(DeploymentSql.INSERT, UUID.class, orgId, projectId, serviceId, release.version(),
                    release.environment(), Source.DETECTED.db(), null, release.commitSha(), seen, seen, null);
        }
        if (touched.size() > TOUCH_CACHE_LIMIT) {
            touched.clear();
        }
        touched.put(key, seenAt);
    }

    /**
     * Whether telemetry from a version means a new deployment (INSERT) or a version already
     * known to be running (TOUCH).
     *
     * @param ofService the service's newest deployment, or null
     * @param ofVersion the newest deployment of the observed version, or null
     */
    static Action decide(Known ofService, Known ofVersion, Instant now) {
        if (ofVersion == null) {
            return Action.INSERT;                                   // never seen before
        }
        if (ofService != null && ofService.id().equals(ofVersion.id())) {
            return Action.TOUCH;                                    // the current version, maybe after idling
        }
        if (ofVersion.lastSeenAt() == null) {
            // Announced or recorded but not seen yet: this telemetry confirms it.
            return ofVersion.deployedAt().isAfter(now.minus(ANNOUNCED_MATCH)) ? Action.TOUCH : Action.INSERT;
        }
        // A non-current version: still reporting (rolling update) or back after a gap (rollback).
        return ofVersion.lastSeenAt().isAfter(now.minus(REAPPEAR_GAP)) ? Action.TOUCH : Action.INSERT;
    }

    // ------------------------------------------------------------------ announce / record / read

    /** A pipeline's announcement, authenticated by an integration key (tenant context already set). */
    @Transactional
    public DeploymentView announce(UUID orgId, UUID serviceId, DeploymentInput input) {
        UUID projectId = serviceProject(orgId, serviceId);
        UUID id = insert(orgId, projectId, serviceId, input, Source.API, null);
        return view(orgId, id);
    }

    /** A person records a deployment in the web app. */
    @Transactional
    public DeploymentView record(OrgAccess access, UUID serviceId, DeploymentInput input) {
        UUID orgId = access.organizationId();
        UUID projectId = serviceProject(orgId, serviceId);
        UUID id = insert(orgId, projectId, serviceId, input, Source.MANUAL, access.userId());
        DeploymentView view = view(orgId, id);
        audit.record(access.userId(), "deployment.recorded", "deployment", id,
                Map.of("serviceId", serviceId.toString(), "version", view.version()));
        return view;
    }

    @Transactional
    public void delete(OrgAccess access, UUID deploymentId) {
        DeploymentView existing = view(access.organizationId(), deploymentId);
        jdbc.update(DeploymentSql.DELETE, deploymentId, access.organizationId());
        audit.record(access.userId(), "deployment.deleted", "deployment", deploymentId,
                Map.of("serviceId", existing.serviceId().toString(), "version", existing.version(),
                        "source", existing.source()));
    }

    /** Deployments in [from, to), newest first; defaults to the last 30 days. */
    @Transactional(readOnly = true)
    public DeploymentList list(OrgAccess access, String from, String to, UUID serviceId, UUID projectId,
                               Integer limit) {
        Instant end = parseTime("to", to, clock.instant());
        Instant start = parseTime("from", from, end.minus(DEFAULT_RANGE));
        if (!start.isBefore(end)) {
            throw ApiException.badRequest("INVALID_RANGE", "'from' must be before 'to'");
        }
        if (Duration.between(start, end).compareTo(MAX_RANGE) > 0) {
            throw ApiException.badRequest("INVALID_RANGE", "The range can be at most 400 days");
        }
        int max = limit == null ? 100 : Math.max(1, Math.min(MAX_LIST, limit));
        List<DeploymentView> rows = jdbc.query(DeploymentSql.LIST, DeploymentService::view, access.organizationId(),
                serviceId, serviceId, projectId, projectId, Timestamp.from(start), Timestamp.from(end), max);
        return new DeploymentList(start, end, List.copyOf(rows));
    }

    // ------------------------------------------------------------------ helpers

    private UUID insert(UUID orgId, UUID projectId, UUID serviceId, DeploymentInput input, Source source, UUID userId) {
        Valid v = validate(input, clock.instant());
        return jdbc.queryForObject(DeploymentSql.INSERT, UUID.class, orgId, projectId, serviceId, v.version(),
                v.environment(), source.db(), v.description(), v.commitSha(), Timestamp.from(v.deployedAt()), null,
                userId);
    }

    record Valid(String version, String environment, String description, String commitSha, Instant deployedAt) {
    }

    /** Checks and cleans a pipeline's or a person's input. */
    static Valid validate(DeploymentInput input, Instant now) {
        if (input == null) {
            throw ApiException.badRequest("MALFORMED_JSON", "Body must be a JSON object with at least 'version'");
        }
        List<ApiError.FieldViolation> problems = new ArrayList<>();
        String version = ServiceRelease.clean(input.version(), ServiceRelease.MAX_VERSION);
        if (version == null) {
            problems.add(new ApiError.FieldViolation("version", "is required"));
        } else if (input.version().trim().length() > ServiceRelease.MAX_VERSION) {
            problems.add(new ApiError.FieldViolation("version", "must be at most 128 characters"));
        }
        String environment = ServiceRelease.clean(input.environment(), ServiceRelease.MAX_ENVIRONMENT);
        if (input.environment() != null && input.environment().trim().length() > ServiceRelease.MAX_ENVIRONMENT) {
            problems.add(new ApiError.FieldViolation("environment", "must be at most 64 characters"));
        }
        String description = input.description() == null ? null : input.description().trim();
        if (description != null && description.isEmpty()) {
            description = null;
        }
        if (description != null && description.length() > MAX_DESCRIPTION) {
            problems.add(new ApiError.FieldViolation("description", "must be at most 1000 characters"));
        }
        String commit = null;
        if (input.commitSha() != null && !input.commitSha().isBlank()) {
            commit = ServiceRelease.commit(input.commitSha());
            if (commit == null) {
                problems.add(new ApiError.FieldViolation("commitSha", "must be a hexadecimal commit id (7–64 characters)"));
            }
        }
        Instant deployedAt = now;
        if (input.deployedAt() != null && !input.deployedAt().isBlank()) {
            try {
                deployedAt = Instant.parse(input.deployedAt().trim());
                if (deployedAt.isAfter(now.plus(MAX_FUTURE)) || deployedAt.isBefore(now.minus(MAX_PAST))) {
                    problems.add(new ApiError.FieldViolation("deployedAt",
                            "must be within the last 30 days and not in the future"));
                }
            } catch (DateTimeParseException e) {
                problems.add(new ApiError.FieldViolation("deployedAt", "must be an ISO-8601 time, e.g. 2026-12-01T10:15:00Z"));
            }
        }
        if (!problems.isEmpty()) {
            throw new ValidationFailedException("Deployment rejected", problems);
        }
        return new Valid(version, environment, description, commit, deployedAt);
    }

    private UUID serviceProject(UUID orgId, UUID serviceId) {
        List<UUID> project = jdbc.query(DeploymentSql.SERVICE, (rs, n) -> rs.getObject("project_id", UUID.class),
                serviceId, orgId);
        if (project.isEmpty()) {
            throw ApiException.notFound("SERVICE_NOT_FOUND", "Service not found");
        }
        return project.get(0);
    }

    private DeploymentView view(UUID orgId, UUID id) {
        List<DeploymentView> rows = jdbc.query(DeploymentSql.ONE, DeploymentService::view, orgId, id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("DEPLOYMENT_NOT_FOUND", "Deployment not found");
        }
        return rows.get(0);
    }

    static Instant parseTime(String name, String raw, Instant fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("INVALID_TIME", "'" + name + "' must be an ISO-8601 time");
        }
    }

    private static DeploymentView view(ResultSet rs, int n) throws SQLException {
        return new DeploymentView(rs.getObject("id", UUID.class), rs.getObject("service_id", UUID.class),
                rs.getString("service_name"), rs.getObject("project_id", UUID.class), rs.getString("version"),
                rs.getString("previous_version"), rs.getString("environment"), rs.getString("source"),
                rs.getString("description"), rs.getString("commit_sha"), instant(rs, "deployed_at"),
                instant(rs, "last_seen_at"), instant(rs, "created_at"));
    }

    private static Known known(ResultSet rs, int n) throws SQLException {
        return new Known(rs.getObject("id", UUID.class), rs.getString("version"), instant(rs, "deployed_at"),
                instant(rs, "last_seen_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static <T> T first(List<T> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }
}
