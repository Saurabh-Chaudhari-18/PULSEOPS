package com.pulseops.retention.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.pulseops.audit.service.AuditService;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.jobs.JobLeases;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.retention.service.RetentionPolicy.DataType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Retention settings per organization and the cleanup job that enforces them (ADR-029).
 * Deletes run in small batches, each its own short transaction, under the organization's
 * tenant context, so cleanup never holds long locks or crosses tenants.
 */
@Service
public class RetentionService {

    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);
    static final int USAGE_CAP = 1_000_000;
    static final int MAX_BATCHES_PER_TYPE = 200;

    public record TypeView(String dataType, String label, int retentionDays, int defaultDays, boolean custom,
                           Long rows, boolean rowsCapped, Instant oldest) {
    }

    public record Status(boolean enabled, Instant lastRunAt, Instant lastSuccessAt, String lastError,
                         int organizations, Map<String, Long> deleted) {
        static final Status NEVER_RUN = new Status(true, null, null, null, 0, Map.of());
    }

    private final JobLeases leases;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AuditService audit;
    private final Clock clock;
    private final PulseOpsProperties.Retention settings;
    private final AtomicReference<Status> status = new AtomicReference<>(Status.NEVER_RUN);

    public RetentionService(JdbcTemplate jdbc, TransactionTemplate tx, AuditService audit, Clock clock,
                            PulseOpsProperties props, JobLeases leases) {
        this.leases = leases;
        this.jdbc = jdbc;
        this.tx = tx;
        this.audit = audit;
        this.clock = clock;
        this.settings = props.retention();
    }

    // ---------------------------------------------------------------------------- settings

    public List<TypeView> list(OrgAccess access, boolean withUsage) {
        Map<String, Integer> custom = overrides(access.organizationId());
        List<TypeView> out = new ArrayList<>();
        for (DataType t : DataType.values()) {
            int def = RetentionPolicy.defaultDays(t, settings);
            Integer own = custom.get(t.code);
            Long rows = null;
            Instant oldest = null;
            if (withUsage) {
                Map<String, Object> u = jdbc.queryForMap(t.usageSql(), access.organizationId(), USAGE_CAP + 1,
                        access.organizationId());
                rows = ((Number) u.get("rows")).longValue();
                Object o = u.get("oldest");
                oldest = o instanceof Timestamp ts ? ts.toInstant() : null;
            }
            out.add(new TypeView(t.code, t.label, own == null ? def : own, def, own != null,
                    rows == null ? null : Math.min(rows, USAGE_CAP), rows != null && rows > USAGE_CAP, oldest));
        }
        return out;
    }

    public List<TypeView> set(OrgAccess access, String dataType, Integer days) {
        DataType t = DataType.of(dataType);
        RetentionPolicy.validateDays(days);
        jdbc.update("""
                INSERT INTO data_retention_policies (organization_id, data_type, retention_days) VALUES (?, ?, ?)
                ON CONFLICT (organization_id, data_type) DO UPDATE SET retention_days = EXCLUDED.retention_days
                """, access.organizationId(), t.code, days);
        audit.record(access.userId(), "retention.updated", "organization", access.organizationId(),
                Map.of("dataType", t.code, "retentionDays", days));
        return list(access, false);
    }

    public List<TypeView> reset(OrgAccess access, String dataType) {
        DataType t = DataType.of(dataType);
        jdbc.update("DELETE FROM data_retention_policies WHERE organization_id = ? AND data_type = ?",
                access.organizationId(), t.code);
        audit.record(access.userId(), "retention.reset", "organization", access.organizationId(),
                Map.of("dataType", t.code));
        return list(access, false);
    }

    private Map<String, Integer> overrides(UUID org) {
        Map<String, Integer> custom = new HashMap<>();
        jdbc.query("SELECT data_type, retention_days FROM data_retention_policies WHERE organization_id = ?",
                rs -> {
                    custom.put(rs.getString(1), rs.getInt(2));
                }, org);
        return custom;
    }

    // ---------------------------------------------------------------------------- cleanup

    public Status status() {
        Status s = status.get();
        return new Status(settings.enabled(), s.lastRunAt(), s.lastSuccessAt(), s.lastError(), s.organizations(),
                s.deleted());
    }

    @Scheduled(initialDelayString = "${pulseops.retention.interval:1h}", fixedDelayString = "${pulseops.retention.interval:1h}")
    public void scheduledRun() {
        if (settings.enabled()) {
            leases.runExclusively("retention", settings.interval(), () -> runOnce(clock.instant()));
        }
    }

    /** Deletes everything older than each organization's retention period. */
    public Status runOnce(Instant now) {
        Map<String, Long> deleted = new LinkedHashMap<>();
        String error = null;
        int orgCount = 0;
        try {
            List<UUID> orgs = tx.execute(s -> {
                jdbc.queryForObject("SELECT set_config('app.discovery', 'on', true)", String.class);
                return jdbc.queryForList("SELECT id FROM organizations ORDER BY id", UUID.class);
            });
            for (UUID org : orgs == null ? List.<UUID>of() : orgs) {
                orgCount++;
                TenantContext.callInOrganization(org, () -> {
                    cleanOrganization(org, now, deleted);
                    return null;
                });
            }
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("Retention cleanup failed", e);
        }
        Status previous = status.get();
        Status next = new Status(settings.enabled(), now, error == null ? now : previous.lastSuccessAt(), error, orgCount,
                Map.copyOf(deleted));
        status.set(next);
        if (error == null && deleted.values().stream().mapToLong(Long::longValue).sum() > 0) {
            log.info("Retention cleanup deleted {}", deleted);
        }
        return next;
    }

    void cleanOrganization(UUID org, Instant now, Map<String, Long> deleted) {
        Map<String, Integer> custom = overrides(org);
        for (DataType t : DataType.values()) {
            int days = custom.getOrDefault(t.code, RetentionPolicy.defaultDays(t, settings));
            Timestamp cutoff = Timestamp.from(now.minus(Duration.ofDays(days)));
            long total = 0;
            for (int batch = 0; batch < MAX_BATCHES_PER_TYPE; batch++) {
                int n = jdbc.update(t.deleteSql(), org, cutoff, settings.batchSize());
                total += n;
                if (n < settings.batchSize()) {
                    break;
                }
            }
            if (total > 0) {
                deleted.merge(t.code, total, Long::sum);
            }
        }
    }
}
