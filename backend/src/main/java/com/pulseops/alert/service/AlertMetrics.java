package com.pulseops.alert.service;

import java.util.List;
import java.util.Locale;

import com.pulseops.common.error.ApiException;

/**
 * What each alert metric measures, in which unit thresholds are given, and how a value is
 * compared and described (ADR-028). Pure, so the rules of every metric are unit-tested.
 */
public final class AlertMetrics {

    public enum Metric {
        ERROR_RATE("error_rate", "Server error rate", "%", true),
        AVAILABILITY("availability", "Availability", "%", true),
        P95_LATENCY("p95_latency", "p95 latency", "ms", true),
        P99_LATENCY("p99_latency", "p99 latency", "ms", true),
        AVG_LATENCY("avg_latency", "Average latency", "ms", true),
        REQUEST_RATE("request_rate", "Request rate", "req/s", false),
        DB_DURATION("db_duration", "Database p95", "ms", true),
        SERVICE_UNAVAILABLE("service_unavailable", "No requests at all", "", false),
        INCIDENT_OPENED("incident_opened", "Incident opened", "", false),
        /** How many times faster than "exactly on budget" an SLO spends its error budget (ADR-035). */
        SLO_BURN_RATE("slo_burn_rate", "SLO burn rate", "×", true);

        public final String code;
        public final String label;
        public final String unit;
        /** Judged only with enough traffic (the rule's minimum number of requests or calls). */
        public final boolean needsTraffic;

        Metric(String code, String label, String unit, boolean needsTraffic) {
            this.code = code;
            this.label = label;
            this.unit = unit;
            this.needsTraffic = needsTraffic;
        }

        public static Metric of(String code) {
            for (Metric m : values()) {
                if (m.code.equals(code)) {
                    return m;
                }
            }
            throw ApiException.badRequest("INVALID_METRIC", "metric must be one of " + codes());
        }

        public boolean hasThreshold() {
            return this != SERVICE_UNAVAILABLE && this != INCIDENT_OPENED;
        }
    }

    public static final List<String> OPERATORS = List.of("gt", "gte", "lt", "lte");

    private AlertMetrics() {
    }

    public static String codes() {
        return String.join(", ", java.util.Arrays.stream(Metric.values()).map(m -> m.code).toList());
    }

    /** Rejects thresholds that cannot mean anything for the metric. */
    public static void validate(Metric metric, String operator, Double threshold) {
        if (!metric.hasThreshold()) {
            return;
        }
        if (operator == null || !OPERATORS.contains(operator)) {
            throw ApiException.badRequest("INVALID_OPERATOR", "operator must be gt, gte, lt or lte");
        }
        if (threshold == null || threshold.isNaN() || threshold.isInfinite() || threshold < 0) {
            throw ApiException.badRequest("INVALID_THRESHOLD", "threshold must be a number of 0 or more");
        }
        if ("%".equals(metric.unit) && threshold > 100) {
            throw ApiException.badRequest("INVALID_THRESHOLD", "a percentage threshold must be between 0 and 100");
        }
        if ("×".equals(metric.unit) && (threshold <= 0 || threshold > 1000)) {
            throw ApiException.badRequest("INVALID_THRESHOLD", "a burn rate must be above 0 and at most 1000");
        }
        if ("ms".equals(metric.unit) && threshold > 3_600_000) {
            throw ApiException.badRequest("INVALID_THRESHOLD", "a latency threshold must be at most 3,600,000 ms");
        }
    }

    public static boolean breached(double value, String operator, double threshold) {
        return switch (operator) {
            case "gt" -> value > threshold;
            case "gte" -> value >= threshold;
            case "lt" -> value < threshold;
            case "lte" -> value <= threshold;
            default -> false;
        };
    }

    public static String symbol(String operator) {
        return switch (operator) {
            case "gt" -> ">";
            case "gte" -> "≥";
            case "lt" -> "<";
            case "lte" -> "≤";
            default -> operator;
        };
    }

    public static String format(Metric metric, double value) {
        return switch (metric.unit) {
            case "%" -> trim(value) + "%";
            case "×" -> trim(Math.round(value * 10) / 10.0) + "×";
            case "ms" -> value < 10 ? String.format(Locale.ROOT, "%.1f ms", value) : Math.round(value) + " ms";
            case "req/s" -> value < 1 ? String.format(Locale.ROOT, "%.1f req/min", value * 60)
                    : String.format(Locale.ROOT, "%.1f req/s", value);
            default -> trim(value);
        };
    }

    /** "Server error rate 7.4% > 5% over 5 min on order-service". */
    public static String describe(Metric metric, double value, String operator, double threshold, int windowSeconds,
                                  String serviceName) {
        return metric.label + " " + format(metric, value) + " " + symbol(operator) + " " + format(metric, threshold)
                + " over " + window(windowSeconds) + " on " + serviceName;
    }

    /** "SLO "Checkout availability" burns its error budget 16.2× too fast over 1 h (alert at ≥ 14.4×)". */
    public static String describeBurn(String sloName, double value, String operator, double threshold, int windowSeconds) {
        return "SLO \"" + sloName + "\" burns its error budget " + format(Metric.SLO_BURN_RATE, value) + " too fast over "
                + window(windowSeconds) + " (alert at " + symbol(operator) + " " + format(Metric.SLO_BURN_RATE, threshold) + ")";
    }

    /** "SLO "Checkout availability" burn rate back to 0.8× (alert at ≥ 14.4×)". */
    public static String describeBurnRecovered(String sloName, double value, String operator, double threshold) {
        return "SLO \"" + sloName + "\" burn rate back to " + format(Metric.SLO_BURN_RATE, value) + " (alert at "
                + symbol(operator) + " " + format(Metric.SLO_BURN_RATE, threshold) + ")";
    }

    /** The short window that must agree with a burn-rate rule's window: a twelfth of it, at least 5 minutes. */
    public static int shortBurnWindow(int windowSeconds) {
        int twelfth = windowSeconds / 12 / 60 * 60;
        return Math.max(300, twelfth);
    }

    /** "Server error rate back to 0.4% (alert at > 5%) on order-service". */
    public static String describeRecovered(Metric metric, double value, String operator, double threshold,
                                           String serviceName) {
        if (metric == Metric.SERVICE_UNAVAILABLE) {
            return "Requests reach " + serviceName + " again";
        }
        return metric.label + " back to " + format(metric, value) + " (alert at " + symbol(operator) + " "
                + format(metric, threshold) + ") on " + serviceName;
    }

    public static String window(int seconds) {
        if (seconds % 3600 == 0) {
            return seconds / 3600 + " h";
        }
        if (seconds % 60 == 0) {
            return seconds / 60 + " min";
        }
        return seconds + " s";
    }

    private static String trim(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e12) {
            return String.valueOf((long) v);
        }
        return String.format(Locale.ROOT, v < 10 ? "%.2f" : "%.1f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
