package com.pulseops.rca.service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.pulseops.rca.service.RcaSignals.Api;
import com.pulseops.rca.service.RcaSignals.Database;
import com.pulseops.rca.service.RcaSignals.Dependency;
import com.pulseops.rca.service.RcaSignals.DeploymentFact;
import com.pulseops.rca.service.RcaSignals.LogPattern;
import com.pulseops.rca.service.RcaSignals.Pair;
import com.pulseops.rca.service.RcaSignals.Pool;
import com.pulseops.rca.service.RcaSignals.ServiceSignals;
import com.pulseops.rca.service.RcaSignals.Signals;

/**
 * Rule-based root-cause hypotheses (ADR-027). Each rule needs a primary signal to fire, then
 * gains confidence for every independent observation that supports it and loses some for each
 * that argues against it. Confidence never exceeds {@link #MAX_CONFIDENCE}: the engine ranks
 * explanations by evidence, it does not confirm them.
 */
public final class RootCauseRules {

    public static final double MAX_CONFIDENCE = 0.9;
    public static final double MIN_CONFIDENCE = 0.25;
    public static final int MAX_HYPOTHESES = 4;
    /** How long before the problem a deployment is still considered (ADR-031). */
    public static final Duration DEPLOYMENT_LOOKBACK = Duration.ofMinutes(60);
    /** A deployment this soon after the detected start still counts: detection starts a little early. */
    static final Duration DEPLOYMENT_GRACE = Duration.ofMinutes(15);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    public record Hypothesis(String code, String title, String summary, double confidence, String serviceName,
                             List<String> observations, List<String> against, List<String> steps,
                             Map<String, Object> evidence) {
    }

    private RootCauseRules() {
    }

    /** Ranked hypotheses, strongest first; a low-confidence fallback when nothing fires. */
    public static List<Hypothesis> evaluate(Signals signals) {
        List<Hypothesis> out = new ArrayList<>();
        for (ServiceSignals s : signals.services()) {
            add(out, slowDatabase(s));
            add(out, poolExhaustion(s));
            add(out, databaseErrors(s));
            add(out, slowDependency(s));
            add(out, failingDependency(s));
            add(out, applicationErrors(s, out));
            add(out, trafficSurge(s));
            add(out, resourceSaturation(s));
            add(out, trafficDrop(s));
            add(out, recentDeployment(s, signals.from()));
        }
        out.sort(Comparator.comparingDouble(Hypothesis::confidence).reversed());
        List<Hypothesis> kept = new ArrayList<>(out.stream().filter(h -> h.confidence() >= MIN_CONFIDENCE)
                .limit(MAX_HYPOTHESES).toList());
        if (kept.isEmpty()) {
            kept.add(fallback(signals));
        }
        return List.copyOf(kept);
    }

    private static void add(List<Hypothesis> out, Hypothesis h) {
        if (h != null) {
            out.add(h);
        }
    }

    /** Collects observations and moves confidence within [0, MAX]. */
    private static final class Score {
        double value;
        final List<String> observations = new ArrayList<>();
        final List<String> against = new ArrayList<>();
        final Map<String, Object> evidence = new LinkedHashMap<>();

        Score(double base, String primary) {
            value = base;
            observations.add(primary);
        }

        void support(boolean condition, double weight, String observation) {
            if (condition) {
                value += weight;
                observations.add(observation);
            }
        }

        void oppose(boolean condition, double weight, String observation) {
            if (condition) {
                value -= weight;
                against.add(observation);
            }
        }

        double confidence() {
            return Math.round(Math.max(0, Math.min(MAX_CONFIDENCE, value)) * 100) / 100.0;
        }
    }

    // ------------------------------------------------------------------------------ rules

    static Hypothesis slowDatabase(ServiceSignals s) {
        Database db = s.database();
        if (db == null || !db.p95Ms().rose(2.0, 50) || db.p95Ms().now() < 100) {
            return null;
        }
        Api api = s.api();
        Score score = new Score(0.45, "Database p95 " + change(db.p95Ms(), Unit.MS) + ".");
        score.support(api != null && api.p95Ms().rose(1.5, 50), 0.15,
                "Request p95 " + (api == null ? "" : change(api.p95Ms(), Unit.MS)) + ".");
        score.support(db.shareOfRequestTime() != null && db.shareOfRequestTime() >= 0.5, 0.15,
                "Database calls take " + pct(db.shareOfRequestTime()) + " of request time.");
        if (db.top() != null) {
            Double r = db.top().p95Ms().ratio();
            score.support(r != null && r >= 3 || db.top().shareOfTime() != null && db.top().shareOfTime() >= 0.5, 0.1,
                    "One statement dominates: " + shorten(db.top().operation()) + " (p95 "
                            + change(db.top().p95Ms(), Unit.MS) + ", " + pct(db.top().shareOfTime())
                            + " of database time).");
            score.evidence.put("operation", db.top().operation());
            if (db.top().slowestTraceId() != null) {
                score.evidence.put("traceIds", List.of(db.top().slowestTraceId()));
            }
        }
        score.oppose(api != null && api.p95Ms().known() && !api.p95Ms().rose(1.2, 20), 0.2,
                "Request latency did not rise, so users may not be affected by the slower calls.");
        Pool pool = s.pool();
        score.support(pool != null && pool.utilisation() != null && pool.utilisation() >= 0.9, 0.05,
                "The connection pool filled up, consistent with connections held by slow statements.");
        evidenceTraces(score, s.slowTraceIds());
        String table = db.top() != null && db.top().table() != null ? " on " + db.top().table() : "";
        return new Hypothesis("slow_database", "Slow database queries",
                "Database calls of " + s.serviceName() + " became much slower" + table
                        + ", and the requests that make them slowed down with them.",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Run EXPLAIN (ANALYZE, BUFFERS) on the slowest statement and look for sequential scans or bad estimates.",
                        "Check for missing or unused indexes on the tables it reads.",
                        "Look for lock waits and long transactions on the database server (e.g. pg_stat_activity, pg_locks).",
                        "Check database server CPU, I/O and connections, and whether a deployment or migration changed the query.",
                        "Open the slowest trace to confirm where the time is spent."),
                score.evidence);
    }

    static Hypothesis poolExhaustion(ServiceSignals s) {
        Pool pool = s.pool();
        if (pool == null) {
            return null;
        }
        Double util = pool.utilisation();
        boolean pending = pool.peakPending() != null && pool.peakPending() > 0;
        if ((util == null || util < 0.9) && !pending) {
            return null;
        }
        Score score = new Score(0.45, util != null
                ? "Connection pool peaked at " + fmt(pool.peakUsed()) + " of " + fmt(pool.max()) + " connections ("
                        + pct(util) + ")."
                : "Requests waited for a database connection.");
        score.support(pending && util != null, 0.15, "Up to " + fmt(pool.peakPending()) + " requests waited for a connection.");
        Api api = s.api();
        score.support(api != null && api.p95Ms().rose(1.5, 50), 0.1, "Request p95 " + (api == null ? "" : change(api.p95Ms(), Unit.MS)) + ".");
        score.support(api != null && api.errorRate().rose(3, 0.01), 0.1,
                "Server errors " + (api == null ? "" : change(api.errorRate(), Unit.PCT)) + " (timeouts waiting for connections fail requests).");
        Database db = s.database();
        score.support(db != null && db.p95Ms().rose(2, 50), 0.05,
                "Database calls also slowed down, so connections are held longer.");
        evidenceTraces(score, s.slowTraceIds());
        return new Hypothesis("pool_exhaustion", "Database connection pool exhaustion",
                "The connection pool of " + s.serviceName() + " ran out of free connections, so requests queued for one.",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Compare the pool size with the number of concurrent requests the service handles.",
                        "Look for connection leaks or long transactions (HikariCP: leakDetectionThreshold).",
                        "Fix slow statements first: they hold connections longer and exhaust the pool.",
                        "Increase the pool size only if the database can take more connections."),
                score.evidence);
    }

    static Hypothesis databaseErrors(ServiceSignals s) {
        Database db = s.database();
        if (db == null || db.errorsNow() < 5 || !db.errorRate().rose(3, 0.05)) {
            return null;
        }
        Score score = new Score(0.5, "Failed database calls " + change(db.errorRate(), Unit.PCT) + " (" + db.errorsNow() + " failures).");
        Api api = s.api();
        score.support(api != null && api.errorRate().rose(3, 0.01), 0.2, "Server errors " + (api == null ? "" : change(api.errorRate(), Unit.PCT)) + ".");
        if (!db.errorMessages().isEmpty()) {
            score.support(true, 0.05, "Most common database error: " + shorten(db.errorMessages().get(0)));
            score.evidence.put("errorMessages", db.errorMessages());
        }
        evidenceTraces(score, s.errorTraceIds());
        return new Hypothesis("database_errors", "Database errors",
                "Database calls of " + s.serviceName() + " started failing, and requests that depend on them return errors.",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Read the database error messages: connection refused, timeouts, deadlocks and constraint violations need different fixes.",
                        "Check that the database is reachable and has free connections and disk space.",
                        "Check recent schema migrations and credential or configuration changes.",
                        "Open a failing trace to see which statement fails."),
                score.evidence);
    }

    static Hypothesis slowDependency(ServiceSignals s) {
        Dependency worst = null;
        for (Dependency d : s.dependencies()) {
            if (d.callsNow() >= 5 && d.p95Ms().rose(2, 100) && d.p95Ms().now() >= 200
                    && (worst == null || d.p95Ms().now() > worst.p95Ms().now())) {
                worst = d;
            }
        }
        if (worst == null) {
            return null;
        }
        Score score = new Score(0.45, "Outgoing call \"" + worst.name() + "\" p95 " + change(worst.p95Ms(), Unit.MS) + ".");
        Api api = s.api();
        score.support(api != null && api.p95Ms().rose(1.5, 50), 0.15, "Request p95 " + (api == null ? "" : change(api.p95Ms(), Unit.MS)) + ".");
        Database db = s.database();
        score.oppose(db != null && db.p95Ms().rose(2, 50), 0.15, "The database slowed down too, which could explain the latency instead.");
        score.support(db == null || !db.p95Ms().rose(1.5, 20), 0.1, "Database calls did not slow down.");
        if (worst.slowestTraceId() != null) {
            score.evidence.put("traceIds", List.of(worst.slowestTraceId()));
        }
        score.evidence.put("dependency", worst.name());
        return new Hypothesis("slow_dependency", "Slow downstream dependency",
                s.serviceName() + " waits longer for a service it calls (\"" + worst.name() + "\").",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Open the slowest trace and follow the outgoing call into the downstream service.",
                        "Check that service's own health, latency and recent deployments.",
                        "Check timeouts and retries on the calling side: retries multiply load on a slow dependency.",
                        "Consider a circuit breaker or a fallback so one slow dependency cannot stall every request."),
                score.evidence);
    }

    static Hypothesis failingDependency(ServiceSignals s) {
        Dependency worst = null;
        for (Dependency d : s.dependencies()) {
            if (d.errorsNow() >= 5 && d.errorRate() >= 0.1 && (worst == null || d.errorsNow() > worst.errorsNow())) {
                worst = d;
            }
        }
        if (worst == null) {
            return null;
        }
        Score score = new Score(0.45, "Outgoing call \"" + worst.name() + "\" failed " + worst.errorsNow() + " of "
                + worst.callsNow() + " times (" + pct(worst.errorRate()) + ").");
        Api api = s.api();
        score.support(api != null && api.errorRate().rose(3, 0.01), 0.2, "Server errors " + (api == null ? "" : change(api.errorRate(), Unit.PCT)) + ".");
        score.evidence.put("dependency", worst.name());
        evidenceTraces(score, s.errorTraceIds());
        return new Hypothesis("failing_dependency", "Failing downstream dependency",
                "A service that " + s.serviceName() + " calls (\"" + worst.name() + "\") returns errors.",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Open a failing trace to see the error the downstream service returned.",
                        "Check that service's health, logs and recent deployments.",
                        "Check credentials, certificates and network rules between the two services.",
                        "Make the caller degrade gracefully when the dependency fails."),
                score.evidence);
    }

    static Hypothesis applicationErrors(ServiceSignals s, List<Hypothesis> found) {
        Api api = s.api();
        if (api == null || !api.errorRate().rose(3, 0.01)) {
            return null;
        }
        Score score = new Score(0.35, "Server errors " + change(api.errorRate(), Unit.PCT) + ".");
        LogPattern top = null;
        long newErrors = 0;
        for (LogPattern p : s.logPatterns()) {
            if (!"ERROR".equals(p.level()) && !"FATAL".equals(p.level())) {
                continue;
            }
            long added = Math.max(0, p.countNow() - p.countBase());
            newErrors += added;
            if (added > 0 && (top == null || added > top.countNow() - top.countBase())) {
                top = p;
            }
        }
        if (top != null) {
            long added = top.countNow() - top.countBase();
            score.support(true, 0.15, "New error log lines: \"" + shorten(top.sample()) + "\" (" + top.countNow()
                    + " times, " + top.countBase() + " before).");
            score.support(newErrors > 0 && added * 2 >= newErrors, 0.1, "That one message accounts for most of the new errors.");
            score.evidence.put("logMessage", top.sample());
            if (top.traceId() != null) {
                score.evidence.put("traceIds", List.of(top.traceId()));
            }
        }
        boolean explained = found.stream().anyMatch(h -> s.serviceName().equals(h.serviceName())
                && (h.code().equals("database_errors") || h.code().equals("failing_dependency") || h.code().equals("pool_exhaustion")));
        score.oppose(explained, 0.15, "Database or dependency failures found above may be the source of these errors.");
        if (!score.evidence.containsKey("traceIds")) {
            evidenceTraces(score, s.errorTraceIds());
        }
        return new Hypothesis("application_errors", top == null ? "Errors in the application" : "Application error: " + shorten(top.sample()),
                s.serviceName() + " started answering requests with server errors"
                        + (top == null ? "." : ", together with a new error in its logs."),
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Read the error log lines and their stack traces, and open a failing trace.",
                        "Check whether a deployment or configuration change happened just before the errors began.",
                        "Check which endpoints fail: one endpoint points to its code path, all endpoints to shared infrastructure.",
                        "Roll back the latest change if the errors began with it."),
                score.evidence);
    }

    static Hypothesis trafficSurge(ServiceSignals s) {
        Api api = s.api();
        if (api == null || !api.requestsPerSecond().rose(2, 0.5)) {
            return null;
        }
        boolean hurt = api.p95Ms().rose(1.5, 50) || api.errorRate().rose(3, 0.01);
        Score score = new Score(hurt ? 0.4 : 0.2, "Traffic " + change(api.requestsPerSecond(), Unit.RATE) + ".");
        score.support(api.p95Ms().rose(1.5, 50), 0.1, "Request p95 " + change(api.p95Ms(), Unit.MS) + ".");
        score.support(api.errorRate().rose(3, 0.01), 0.1, "Server errors " + change(api.errorRate(), Unit.PCT) + ".");
        score.support(s.runtime() != null && s.runtime().cpuPeak() != null && s.runtime().cpuPeak() >= 0.8, 0.15,
                "CPU peaked at " + pct(s.runtime() == null ? null : s.runtime().cpuPeak()) + ".");
        score.support(s.pool() != null && s.pool().utilisation() != null && s.pool().utilisation() >= 0.9, 0.1,
                "The connection pool filled up under the extra load.");
        evidenceTraces(score, s.slowTraceIds());
        return new Hypothesis("traffic_surge", "Traffic surge beyond capacity",
                s.serviceName() + " received much more traffic than usual" + (hurt ? " and slowed down or failed under the load." : "."),
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Find where the extra traffic comes from (a client, a batch job, a retry storm, a crawler).",
                        "Scale out or raise limits if the traffic is legitimate.",
                        "Rate-limit or block it if it is not.",
                        "Check retries: a slow service plus aggressive client retries multiplies traffic."),
                score.evidence);
    }

    static Hypothesis resourceSaturation(ServiceSignals s) {
        if (s.runtime() == null) {
            return null;
        }
        Double cpu = s.runtime().cpuPeak();
        Double heap = s.runtime().heapPeakRatio();
        boolean cpuHigh = cpu != null && cpu >= 0.85;
        boolean heapHigh = heap != null && heap >= 0.9;
        if (!cpuHigh && !heapHigh) {
            return null;
        }
        Score score = new Score(0.35, cpuHigh ? "CPU peaked at " + pct(cpu) + "." : "Heap memory peaked at " + pct(heap) + " of its limit.");
        score.support(cpuHigh && heapHigh, 0.1, "Heap memory peaked at " + pct(heap) + " of its limit.");
        Api api = s.api();
        score.support(api != null && api.p95Ms().rose(1.5, 50), 0.15, "Request p95 " + (api == null ? "" : change(api.p95Ms(), Unit.MS)) + ".");
        score.oppose(api != null && api.requestsPerSecond().rose(2, 0.5), 0.1, "Traffic also rose, which may be the real driver.");
        return new Hypothesis("resource_saturation", heapHigh && !cpuHigh ? "Memory pressure" : "CPU saturation",
                s.serviceName() + " ran out of " + (heapHigh && !cpuHigh ? "memory headroom (frequent garbage collection slows every request)" : "CPU") + ".",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        heapHigh ? "Check garbage-collection logs and heap usage; take a heap dump if memory keeps growing (a leak)." : "Profile the service to find what uses the CPU.",
                        "Check whether a deployment changed resource use.",
                        "Raise the CPU or memory limit, or scale out, if the load is legitimate."),
                score.evidence);
    }

    static Hypothesis trafficDrop(ServiceSignals s) {
        Api api = s.api();
        if (api == null || !api.requestsPerSecond().fell(0.5, 0.2)) {
            return null;
        }
        Score score = new Score(0.45, "Traffic " + change(api.requestsPerSecond(), Unit.RATE) + ".");
        score.support(api.requestsNow() == 0, 0.15, "No requests at all in the period.");
        return new Hypothesis("traffic_drop", "Traffic stopped reaching the service",
                "Far fewer requests reached " + s.serviceName() + " than usual: clients, a gateway or the network in front of it may be failing.",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        "Check that the service is running and passes its health checks.",
                        "Check the load balancer, gateway, DNS and network rules in front of it.",
                        "Check the clients that normally call it for errors of their own.",
                        "Check whether a deployment removed or renamed routes."),
                score.evidence);
    }

    /** A new version of the service started shortly before the problem (ADR-031). */
    static Hypothesis recentDeployment(ServiceSignals s, Instant problemStart) {
        if (problemStart == null || s.deployments().isEmpty()) {
            return null;
        }
        DeploymentFact d = null;
        for (DeploymentFact f : s.deployments()) {         // newest first
            if (!f.deployedAt().isAfter(problemStart.plus(DEPLOYMENT_GRACE))
                    && !f.deployedAt().isBefore(problemStart.minus(DEPLOYMENT_LOOKBACK))) {
                d = f;
                break;
            }
        }
        if (d == null) {
            return null;
        }
        long minutesBefore = Duration.between(d.deployedAt(), problemStart).toMinutes();
        boolean close = Math.abs(minutesBefore) <= 15;
        String when = minutesBefore > 2 ? minutesBefore + " minutes before the problem began"
                : "around the time the problem began";
        String verb = "detected".equals(d.source()) ? "first reported by the service at " : "deployed at ";
        Score score = new Score(close ? 0.45 : 0.3, "Version " + d.version() + " was " + verb
                + CLOCK.format(d.deployedAt()) + ", " + when + ".");
        Api api = s.api();
        boolean errorsRose = api != null && api.errorRate().rose(3, 0.01);
        boolean slower = api != null && api.p95Ms().rose(1.5, 50);
        LogPattern newError = null;
        for (LogPattern p : s.logPatterns()) {
            if (("ERROR".equals(p.level()) || "FATAL".equals(p.level())) && p.countBase() == 0 && p.countNow() > 0
                    && (newError == null || p.countNow() > newError.countNow())) {
                newError = p;
            }
        }
        score.support(errorsRose, 0.1, "Server errors " + (api == null ? "" : change(api.errorRate(), Unit.PCT)) + ".");
        score.support(slower, 0.1, "Request p95 " + (api == null ? "" : change(api.p95Ms(), Unit.MS)) + ".");
        score.support(newError != null, 0.1, newError == null ? "" : "An error message never seen before appeared: \""
                + shorten(newError.sample()) + "\" (" + newError.countNow() + " times).");
        score.oppose(!errorsRose && !slower && newError == null, 0.1,
                "This service's errors and latency did not change measurably.");
        boolean trafficShift = api != null && (api.requestsPerSecond().rose(2, 0.5) || api.requestsPerSecond().fell(0.5, 0.2));
        score.oppose(trafficShift, 0.1, "Traffic also changed sharply, which can cause this on its own.");

        Map<String, Object> evidence = score.evidence;
        evidence.put("version", d.version());
        if (d.previousVersion() != null) {
            evidence.put("previousVersion", d.previousVersion());
        }
        evidence.put("deployedAt", d.deployedAt().toString());
        evidence.put("deploymentSource", d.source());
        if (d.commitSha() != null) {
            evidence.put("commitSha", d.commitSha());
        }
        if (d.environment() != null) {
            evidence.put("environment", d.environment());
        }
        evidenceTraces(score, errorsRose ? s.errorTraceIds() : s.slowTraceIds());

        String previous = d.previousVersion();
        boolean redeploy = previous != null && previous.equals(d.version());
        String steps1 = previous == null || redeploy
                ? "Look at what changed in version " + d.version() + ": code, configuration, dependencies and database migrations."
                : "Compare version " + d.version() + " with " + previous + ": start with changes to the slow or failing endpoints and queries.";
        String steps2 = previous == null || redeploy
                ? "Roll back if the impact is serious and the change is not clearly safe."
                : "Roll back to " + previous + " if the impact is serious and the change is not clearly safe.";
        return new Hypothesis("recent_deployment", "Deployment of version " + d.version(),
                s.serviceName() + " started running version " + d.version()
                        + (previous == null ? "" : redeploy ? " again" : " (previously " + previous + ")") + " " + when + ".",
                score.confidence(), s.serviceName(), score.observations, score.against, List.of(
                        steps1,
                        steps2,
                        d.commitSha() == null ? "Check the release notes of this version for configuration or migration changes."
                                : "Check commit " + d.commitSha().substring(0, Math.min(12, d.commitSha().length()))
                                + " and the changes before it for configuration or migration changes.",
                        "If the problem continues after a rollback, the deployment was not the cause: follow the other hypotheses."),
                evidence);
    }

    static Hypothesis fallback(Signals signals) {
        List<String> observations = new ArrayList<>();
        for (RcaSignals.AnomalyFact a : signals.anomalies()) {
            if (a.reason() != null) {
                observations.add(a.reason());
            }
        }
        if (observations.isEmpty()) {
            observations.add("No telemetry change stands out in this period.");
        }
        return new Hypothesis("undetermined", "No single cause stands out",
                "The collected telemetry does not point to one explanation. The steps below narrow it down.",
                0.15, null, List.copyOf(observations.subList(0, Math.min(5, observations.size()))), List.of(), List.of(
                        "Open the slowest and failing traces of the affected services.",
                        "Read the warning and error logs from the incident's start.",
                        "Check for deployments or configuration changes just before it began.",
                        "Check the health of the databases and services they depend on."),
                Map.of());
    }

    // ---------------------------------------------------------------------------- helpers

    private static void evidenceTraces(Score score, List<String> traceIds) {
        if (!score.evidence.containsKey("traceIds") && traceIds != null && !traceIds.isEmpty()) {
            score.evidence.put("traceIds", List.copyOf(traceIds.subList(0, Math.min(3, traceIds.size()))));
        }
    }

    enum Unit { MS, PCT, RATE }

    /** "rose to 1514 ms from 1.2 ms (×1262)", "is 45 ms (no earlier data)". */
    static String change(Pair p, Unit unit) {
        if (p == null || p.now() == null) {
            return "unknown";
        }
        if (p.base() == null) {
            return "is " + value(p.now(), unit) + " (no earlier data to compare)";
        }
        String direction = p.now() >= p.base() ? "rose to " : "fell to ";
        String text = direction + value(p.now(), unit) + " from " + value(p.base(), unit);
        Double r = p.ratio();
        if (r != null && r >= 2) {
            text += " (×" + (r >= 10 ? String.valueOf(Math.round(r)) : String.format(Locale.ROOT, "%.1f", r)) + ")";
        }
        return text;
    }

    static String value(double v, Unit unit) {
        return switch (unit) {
            case MS -> v < 10 ? String.format(Locale.ROOT, "%.1f ms", v)
                    : v < 1000 ? Math.round(v) + " ms" : String.format(Locale.ROOT, "%.2f s", v / 1000);
            case PCT -> pct(v);
            case RATE -> v < 1 ? String.format(Locale.ROOT, "%.1f req/min", v * 60) : String.format(Locale.ROOT, "%.1f req/s", v);
        };
    }

    static String pct(Double v) {
        if (v == null) {
            return "unknown";
        }
        double p = v * 100;
        return p >= 10 ? Math.round(p) + "%" : String.format(Locale.ROOT, "%.1f%%", p);
    }

    static String fmt(Double v) {
        return v == null ? "?" : String.valueOf(Math.round(v));
    }

    static String shorten(String s) {
        if (s == null) {
            return "";
        }
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() > 120 ? one.substring(0, 117) + "..." : one;
    }
}
