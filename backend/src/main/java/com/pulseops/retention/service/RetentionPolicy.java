package com.pulseops.retention.service;

import java.util.Locale;

import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.error.ApiException;

/**
 * What each retention data type covers and its default period (ADR-029). Pure, so the mapping
 * and the deletion predicates are unit-tested.
 */
public final class RetentionPolicy {

    public enum Group { RAW, METRICS, INTELLIGENCE }

    public enum DataType {
        APPLICATION_LOGS("application_logs", "Logs", Group.RAW, "application_logs", "occurred_at", null),
        DISTRIBUTED_TRACES("distributed_traces", "Trace spans", Group.RAW, "distributed_traces", "start_time", null),
        DATABASE_OPERATIONS("database_operations", "Individual database calls", Group.RAW, "database_operations",
                "occurred_at", null),
        TELEMETRY_EVENTS("telemetry_events", "REST events", Group.RAW, "telemetry_events", "occurred_at", null),
        API_METRICS("api_metrics", "Per-minute API metrics", Group.METRICS, "api_metrics", "bucket_start", null),
        METRIC_POINTS("metric_points", "Runtime and pool metrics", Group.METRICS, "metric_points", "bucket_start", null),
        /** Only ended anomalies that no incident links to: incident history keeps its evidence. */
        ANOMALIES("anomalies", "Ended anomalies not linked to an incident", Group.INTELLIGENCE, "anomalies",
                "coalesce(resolved_at, last_seen_at, detected_at)",
                "status IN ('resolved', 'dismissed') AND NOT EXISTS "
                        + "(SELECT 1 FROM incident_anomalies ia WHERE ia.anomaly_id = anomalies.id)"),
        /** Resolved alert episodes; their deliveries go with them. */
        ALERT_HISTORY("alert_history", "Resolved alerts and their deliveries", Group.INTELLIGENCE, "alert_events",
                "resolved_at", "state = 'resolved'"),
        /** Hourly occurrence counts of error issues (ADR-036). */
        ERROR_ISSUE_COUNTS("error_issue_counts", "Hourly error counts", Group.METRICS, "error_issue_counts",
                "bucket_start", null),
        /** Error issues that have not happened for the whole period; their counts go with them. */
        ERROR_ISSUES("error_issues", "Error issues not seen for the period", Group.INTELLIGENCE, "error_issues",
                "last_seen_at", null);

        public final String code;
        public final String label;
        public final Group group;
        final String table;
        final String timeExpression;
        final String extraCondition;

        DataType(String code, String label, Group group, String table, String timeExpression, String extraCondition) {
            this.code = code;
            this.label = label;
            this.group = group;
            this.table = table;
            this.timeExpression = timeExpression;
            this.extraCondition = extraCondition;
        }

        public static DataType of(String code) {
            String c = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
            for (DataType t : values()) {
                if (t.code.equals(c)) {
                    return t;
                }
            }
            throw ApiException.badRequest("INVALID_DATA_TYPE", "Unknown data type: " + code);
        }

        /** Batched delete: org, cutoff, batch size. Table and columns are constants, never input. */
        String deleteSql() {
            return "DELETE FROM " + table + " WHERE id IN (SELECT id FROM " + table
                    + " WHERE organization_id = ? AND " + timeExpression + " < ?"
                    + (extraCondition == null ? "" : " AND " + extraCondition) + " LIMIT ?)";
        }

        /** Rows (up to a cap) and the oldest time, for the usage view: org, cap, org. */
        String usageSql() {
            String where = " WHERE organization_id = ?" + (extraCondition == null ? "" : " AND " + extraCondition);
            return "SELECT (SELECT count(*) FROM (SELECT 1 FROM " + table + where + " LIMIT ?) x) AS rows, "
                    + "(SELECT min(" + timeExpression + ") FROM " + table + where + ") AS oldest";
        }
    }

    public static final int MIN_DAYS = 1;
    public static final int MAX_DAYS = 3650;

    private RetentionPolicy() {
    }

    public static int defaultDays(DataType type, PulseOpsProperties.Retention settings) {
        return switch (type.group) {
            case RAW -> settings.rawDays();
            case METRICS -> settings.metricsDays();
            case INTELLIGENCE -> settings.intelligenceDays();
        };
    }

    public static void validateDays(Integer days) {
        if (days == null || days < MIN_DAYS || days > MAX_DAYS) {
            throw ApiException.badRequest("INVALID_RETENTION", "retentionDays must be between 1 and 3650");
        }
    }
}
