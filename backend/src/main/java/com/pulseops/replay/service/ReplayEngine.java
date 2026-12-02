package com.pulseops.replay.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.pulseops.incident.service.IncidentRules;
import com.pulseops.incident.service.IncidentRules.AnomalyFact;

/**
 * What live detection would have done, minute by minute, kept in memory (ADR-038). Each
 * {@link #step} is one detection pass "as of" a past minute and follows the live rules exactly:
 * <ol>
 *   <li>a finding merges into the active anomaly of the same service, metric and scope (worse
 *       severity, higher score, longer window, one more occurrence), or starts a new one;</li>
 *   <li>an active anomaly not seen for {@code resolveAfter} ends;</li>
 *   <li>unlinked active anomalies join their project's active incident, or open one when they
 *       justify it ({@link IncidentRules#justifiesIncident});</li>
 *   <li>an incident whose anomalies have all ended ends.</li>
 * </ol>
 * Times are the replayed minute, never the clock. Not thread-safe: one engine per replay.
 */
final class ReplayEngine {

    /** One finding of the ML service, with what correlation needs to know about its service. */
    record Detected(UUID projectId, UUID serviceId, String serviceName, String metric, String scope, String type,
                    String severity, Double observed, Double expected, double score, String reason,
                    Instant windowStart, Instant windowEnd, Map<String, Object> evidence) {
    }

    /** An anomaly as the replay saw it; mutable while it is active. */
    static final class Tracked {
        final UUID id = UUID.randomUUID();
        final UUID projectId;
        final UUID serviceId;
        final String serviceName;
        final String metric;
        final String scope;
        final Instant detectedAt;
        String type;
        String severity;
        Double observed;
        Double expected;
        double score;
        String reason;
        Instant lastSeenAt;
        Instant windowStart;
        Instant windowEnd;
        Instant endedAt;
        int occurrences = 1;
        Map<String, Object> evidence;
        Group group;

        Tracked(Detected d, Instant asOf) {
            projectId = d.projectId();
            serviceId = d.serviceId();
            serviceName = d.serviceName();
            metric = d.metric();
            scope = d.scope();
            detectedAt = asOf;
            type = d.type();
            severity = d.severity();
            observed = d.observed();
            expected = d.expected();
            score = Math.max(0, d.score());
            reason = d.reason();
            lastSeenAt = asOf;
            windowStart = d.windowStart();
            windowEnd = d.windowEnd();
            evidence = d.evidence();
        }

        void merge(Detected d, Instant asOf) {
            type = d.type();
            if (IncidentRules.rank(d.severity()) > IncidentRules.rank(severity)) {
                severity = d.severity();
            }
            observed = d.observed();
            expected = d.expected();
            score = Math.max(score, d.score());
            lastSeenAt = asOf;
            if (d.windowEnd() != null && (windowEnd == null || d.windowEnd().isAfter(windowEnd))) {
                windowEnd = d.windowEnd();
            }
            occurrences++;
            evidence = d.evidence();
            reason = d.reason();
        }

        AnomalyFact fact() {
            return new AnomalyFact(serviceName, metric, scope, type, severity, reason);
        }

        String key() {
            return serviceId + "|" + metric + "|" + scope;
        }
    }

    /** A group of anomalies the replay would have opened an incident for. */
    static final class Group {
        final UUID id = UUID.randomUUID();
        final UUID projectId;
        final Instant startedAt;
        final List<Tracked> anomalies = new ArrayList<>();
        Instant endedAt;

        Group(UUID projectId, Instant startedAt) {
            this.projectId = projectId;
            this.startedAt = startedAt;
        }

        List<AnomalyFact> facts() {
            return anomalies.stream().map(Tracked::fact).toList();
        }

        String title() {
            return IncidentRules.title(facts());
        }

        String summary() {
            return IncidentRules.summary(facts());
        }

        String severity() {
            return IncidentRules.worst(anomalies.stream().map(a -> a.severity).toList());
        }

        Instant firstWindowStart() {
            return anomalies.stream().map(a -> a.windowStart).filter(t -> t != null).min(Instant::compareTo)
                    .orElse(startedAt);
        }
    }

    private final Duration resolveAfter;
    private final Map<String, Tracked> active = new LinkedHashMap<>();
    private final List<Tracked> all = new ArrayList<>();
    private final Map<UUID, Group> activeGroups = new LinkedHashMap<>();
    private final List<Group> groups = new ArrayList<>();

    ReplayEngine(Duration resolveAfter) {
        this.resolveAfter = resolveAfter;
    }

    /** One detection pass as of {@code asOf} with what the ML service found then. */
    void step(Instant asOf, List<Detected> found) {
        for (Detected d : found) {
            String key = d.serviceId() + "|" + d.metric() + "|" + d.scope();
            Tracked current = active.get(key);
            if (current != null) {
                current.merge(d, asOf);
            } else {
                Tracked t = new Tracked(d, asOf);
                active.put(key, t);
                all.add(t);
            }
        }

        Instant cutoff = asOf.minus(resolveAfter);
        for (Iterator<Tracked> it = active.values().iterator(); it.hasNext(); ) {
            Tracked t = it.next();
            if (t.lastSeenAt.isBefore(cutoff)) {
                t.endedAt = asOf;
                it.remove();
            }
        }

        Map<UUID, List<Tracked>> unlinked = new LinkedHashMap<>();
        for (Tracked t : active.values()) {
            if (t.group == null) {
                unlinked.computeIfAbsent(t.projectId, k -> new ArrayList<>()).add(t);
            }
        }
        for (Map.Entry<UUID, List<Tracked>> e : unlinked.entrySet()) {
            Group group = activeGroups.get(e.getKey());
            if (group == null) {
                if (!IncidentRules.justifiesIncident(e.getValue().stream().map(Tracked::fact).toList())) {
                    continue;
                }
                group = new Group(e.getKey(), asOf);
                activeGroups.put(e.getKey(), group);
                groups.add(group);
            }
            for (Tracked t : e.getValue()) {
                t.group = group;
                group.anomalies.add(t);
            }
        }

        for (Iterator<Group> it = activeGroups.values().iterator(); it.hasNext(); ) {
            Group g = it.next();
            if (!g.anomalies.isEmpty() && g.anomalies.stream().allMatch(a -> a.endedAt != null)) {
                g.endedAt = asOf;
                it.remove();
            }
        }
    }

    /** Every anomaly found, in the order it was first detected; still active ones have no end. */
    List<Tracked> anomalies() {
        return List.copyOf(all);
    }

    /** Every incident opened, in order; ones still going at the end of the period have no end. */
    List<Group> incidents() {
        return List.copyOf(groups);
    }
}
