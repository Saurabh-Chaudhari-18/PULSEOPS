package com.pulseops.rca.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Everything the root-cause rules look at, collected for an incident's period ("now") and the
 * equally long period just before it ("baseline"). Values are null when the service sent no
 * such data; the rules treat null as "unknown", never as zero.
 */
public final class RcaSignals {

    private RcaSignals() {
    }

    /** One measure in both periods. */
    public record Pair(Double now, Double base) {

        public static Pair of(Double now, Double base) {
            return new Pair(now, base);
        }

        public boolean known() {
            return now != null;
        }

        /** now / base; null when either side is unknown or the baseline is zero. */
        public Double ratio() {
            if (now == null || base == null || base <= 0) {
                return null;
            }
            return now / base;
        }

        /** Rose by at least {@code factor} and by at least {@code minDelta} in absolute terms. */
        public boolean rose(double factor, double minDelta) {
            if (now == null) {
                return false;
            }
            if (base == null || base <= 0) {
                return now >= minDelta;
            }
            return now >= base * factor && now - base >= minDelta;
        }

        /** Fell to at most {@code factor} of a baseline of at least {@code minBase}. */
        public boolean fell(double factor, double minBase) {
            return now != null && base != null && base >= minBase && now <= base * factor;
        }
    }

    /** HTTP traffic of the service. */
    public record Api(long requestsNow, long requestsBase, Pair requestsPerSecond, Pair errorRate, Pair p95Ms,
                      Pair avgMs) {
    }

    /** One statement shape and how it changed. */
    public record Statement(String operation, String table, long calls, Pair p95Ms, Double shareOfTime,
                            String slowestTraceId) {
    }

    /** Database calls of the service; {@code shareOfRequestTime} = database time / request time. */
    public record Database(long callsNow, Pair p95Ms, Pair errorRate, long errorsNow, long slowCallsNow,
                           Double shareOfRequestTime, Statement top, List<String> errorMessages) {
    }

    /** Connection-pool gauges (peak in use vs maximum, waiting requests), when reported. */
    public record Pool(Double peakUsed, Double max, Double peakPending) {

        public Double utilisation() {
            return peakUsed == null || max == null || max <= 0 ? null : peakUsed / max;
        }
    }

    /** JVM runtime peaks, when reported. */
    public record Runtime(Double cpuPeak, Double heapPeakRatio) {
    }

    /** Outbound (non-database) client calls by name, e.g. "GET" to the inventory service. */
    public record Dependency(String name, long callsNow, long errorsNow, Pair p95Ms, String slowestTraceId) {

        public double errorRate() {
            return callsNow == 0 ? 0 : (double) errorsNow / callsNow;
        }
    }

    /** Warning/error log lines grouped by message shape (numbers and IDs removed). */
    public record LogPattern(String fingerprint, String sample, String level, long countNow, long countBase,
                             String traceId) {
    }

    public record AnomalyFact(String metric, String scope, String severity, String reason) {
    }

    /** A deployment of the service shortly before or during the problem (ADR-031). */
    public record DeploymentFact(String version, String previousVersion, Instant deployedAt, String source,
                                 String environment, String commitSha) {
    }

    public record ServiceSignals(UUID serviceId, String serviceName, Api api, Database database, Pool pool,
                                 Runtime runtime, List<Dependency> dependencies, List<LogPattern> logPatterns,
                                 List<String> slowTraceIds, List<String> errorTraceIds,
                                 List<DeploymentFact> deployments) {

        public ServiceSignals {
            deployments = deployments == null ? List.of() : List.copyOf(deployments);
        }

        /** Signals without deployment information. */
        public ServiceSignals(UUID serviceId, String serviceName, Api api, Database database, Pool pool,
                              Runtime runtime, List<Dependency> dependencies, List<LogPattern> logPatterns,
                              List<String> slowTraceIds, List<String> errorTraceIds) {
            this(serviceId, serviceName, api, database, pool, runtime, dependencies, logPatterns, slowTraceIds,
                    errorTraceIds, List.of());
        }
    }

    public record Signals(Instant from, Instant to, Instant baselineFrom, List<AnomalyFact> anomalies,
                          List<ServiceSignals> services) {
    }
}
