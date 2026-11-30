package com.pulseops.topology.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.monitoring.service.TimeWindow;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which services call which, and what they depend on outside PulseOps, built from spans
 * (ADR-033). Calls are measured on the caller's side: what the caller experienced.
 */
@Service
public class TopologyService {

    /** Spans are raw data; a week keeps the query fast and matches typical raw retention. */
    public static final Duration MAX_RANGE = Duration.ofDays(7);

    public enum NodeType { SERVICE, DATABASE, EXTERNAL, MESSAGING }

    /**
     * @param id        stable within one map: {@code service:<uuid>}, {@code database:<system>/<name>},
     *                  {@code external:<host>}, {@code messaging:<destination>}
     * @param detail    project name for services, database system for databases
     */
    public record Node(String id, NodeType type, String name, UUID serviceId, UUID projectId, String detail) {
    }

    public record Edge(String source, String target, long calls, double callsPerMinute, long errors, Double errorRate,
                       Double p95Ms, Double avgMs) {
    }

    public record DependencyMap(Instant from, Instant to, List<Node> nodes, List<Edge> edges) {
    }

    record ServiceRow(UUID id, String name, UUID projectId, String projectName) {
    }

    private final JdbcTemplate jdbc;

    public TopologyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public DependencyMap map(OrgAccess access, TimeWindow window, UUID projectId, UUID serviceId) {
        if (Duration.between(window.from(), window.to()).compareTo(MAX_RANGE) > 0) {
            throw ApiException.badRequest("INVALID_RANGE", "The dependency map covers at most 7 days");
        }
        UUID org = access.organizationId();
        Timestamp from = Timestamp.from(window.from());
        Timestamp to = Timestamp.from(window.to());
        double minutes = Math.max(1, Duration.between(window.from(), window.to()).toSeconds() / 60.0);

        Map<UUID, ServiceRow> services = new LinkedHashMap<>();
        jdbc.query(TopologySql.SERVICES, rs -> {
            ServiceRow row = new ServiceRow(rs.getObject("id", UUID.class), rs.getString("name"),
                    rs.getObject("project_id", UUID.class), rs.getString("project_name"));
            services.put(row.id(), row);
        }, org);

        Map<String, Node> others = new LinkedHashMap<>();
        List<Edge> edges = new ArrayList<>();
        jdbc.query(TopologySql.SERVICE_EDGES, rs -> {
            edges.add(edge(rs, serviceNode(rs.getObject("source_id", UUID.class)),
                    serviceNode(rs.getObject("target_id", UUID.class)), minutes));
        }, org, from, to);
        jdbc.query(TopologySql.DATABASE_EDGES, rs -> {
            String system = rs.getString("db_system");
            String name = rs.getString("db_name");
            String id = "database:" + system.toLowerCase(Locale.ROOT) + "/" + (name == null ? "" : name);
            others.putIfAbsent(id, new Node(id, NodeType.DATABASE, name == null ? system : name, null, null, system));
            edges.add(edge(rs, serviceNode(rs.getObject("source_id", UUID.class)), id, minutes));
        }, org, from, to);
        jdbc.query(TopologySql.EXTERNAL_EDGES, rs -> {
            NodeType type = "messaging".equals(rs.getString("target_type")) ? NodeType.MESSAGING : NodeType.EXTERNAL;
            String target = rs.getString("target");
            String id = type.name().toLowerCase(Locale.ROOT) + ":" + target.toLowerCase(Locale.ROOT);
            others.putIfAbsent(id, new Node(id, type, target, null, null, null));
            edges.add(edge(rs, serviceNode(rs.getObject("source_id", UUID.class)), id, minutes));
        }, org, from, to);

        return assemble(window.from(), window.to(), services, others, edges, projectId, serviceId);
    }

    /**
     * Keeps live services (of the project, if given) and what they call; with a service, keeps
     * only its callers and callees. Edges from deleted services are dropped.
     */
    static DependencyMap assemble(Instant from, Instant to, Map<UUID, ServiceRow> services, Map<String, Node> others,
                                  List<Edge> allEdges, UUID projectId, UUID serviceId) {
        Map<String, Node> serviceNodes = new LinkedHashMap<>();
        for (ServiceRow s : services.values()) {
            serviceNodes.put(serviceNode(s.id()), new Node(serviceNode(s.id()), NodeType.SERVICE, s.name(), s.id(),
                    s.projectId(), s.projectName()));
        }
        String focus = serviceId == null ? null : serviceNode(serviceId);
        if (focus != null && !serviceNodes.containsKey(focus)) {
            throw ApiException.notFound("SERVICE_NOT_FOUND", "Service not found");
        }
        List<Edge> edges = new ArrayList<>();
        for (Edge e : allEdges) {
            Node source = serviceNodes.get(e.source());
            if (source == null) {
                continue;                                   // caller deleted
            }
            Node target = serviceNodes.get(e.target());
            if (e.target().startsWith("service:") && target == null) {
                continue;                                   // callee deleted
            }
            boolean inProject = projectId == null || projectId.equals(source.projectId())
                    || (target != null && projectId.equals(target.projectId()));
            boolean touchesFocus = focus == null || focus.equals(e.source()) || focus.equals(e.target());
            if (inProject && touchesFocus) {
                edges.add(e);
            }
        }
        edges.sort(Comparator.comparingLong(Edge::calls).reversed());

        Set<String> used = new LinkedHashSet<>();
        for (Edge e : edges) {
            used.add(e.source());
            used.add(e.target());
        }
        List<Node> nodes = new ArrayList<>();
        for (Node n : serviceNodes.values()) {
            boolean listed = focus != null ? used.contains(n.id()) || n.id().equals(focus)
                    : used.contains(n.id()) || projectId == null || projectId.equals(n.projectId());
            if (listed) {
                nodes.add(n);
            }
        }
        for (Node n : others.values()) {
            if (used.contains(n.id())) {
                nodes.add(n);
            }
        }
        return new DependencyMap(from, to, List.copyOf(nodes), List.copyOf(edges));
    }

    static String serviceNode(UUID id) {
        return "service:" + id;
    }

    private static Edge edge(ResultSet rs, String source, String target, double minutes) throws SQLException {
        long calls = rs.getLong("calls");
        long errors = rs.getLong("errors");
        return new Edge(source, target, calls, Math.round(calls / minutes * 100) / 100.0, errors,
                calls == 0 ? null : (double) errors / calls, num(rs, "p95_ms"), num(rs, "avg_ms"));
    }

    private static Double num(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : Math.round(v * 100) / 100.0;
    }
}
