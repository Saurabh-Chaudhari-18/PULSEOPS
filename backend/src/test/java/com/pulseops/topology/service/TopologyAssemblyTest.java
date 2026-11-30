package com.pulseops.topology.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.pulseops.common.error.ApiException;
import com.pulseops.topology.service.TopologyService.DependencyMap;
import com.pulseops.topology.service.TopologyService.Edge;
import com.pulseops.topology.service.TopologyService.Node;
import com.pulseops.topology.service.TopologyService.NodeType;
import com.pulseops.topology.service.TopologyService.ServiceRow;
import org.junit.jupiter.api.Test;

class TopologyAssemblyTest {

    private static final Instant FROM = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-01T11:00:00Z");
    private final UUID shop = UUID.randomUUID();
    private final UUID billing = UUID.randomUUID();
    private final UUID orders = UUID.randomUUID();
    private final UUID inventory = UUID.randomUUID();
    private final UUID invoices = UUID.randomUUID();
    private final UUID idle = UUID.randomUUID();
    private final UUID deleted = UUID.randomUUID();

    private Map<UUID, ServiceRow> services() {
        Map<UUID, ServiceRow> m = new LinkedHashMap<>();
        m.put(orders, new ServiceRow(orders, "orders", shop, "Shop"));
        m.put(inventory, new ServiceRow(inventory, "inventory", shop, "Shop"));
        m.put(invoices, new ServiceRow(invoices, "invoices", billing, "Billing"));
        m.put(idle, new ServiceRow(idle, "idle", shop, "Shop"));
        return m;
    }

    private Map<String, Node> others() {
        Map<String, Node> m = new LinkedHashMap<>();
        m.put("database:postgresql/orders", new Node("database:postgresql/orders", NodeType.DATABASE, "orders", null,
                null, "postgresql"));
        m.put("external:api.stripe.com", new Node("external:api.stripe.com", NodeType.EXTERNAL, "api.stripe.com",
                null, null, null));
        return m;
    }

    private static Edge edge(String source, String target, long calls) {
        return new Edge(source, target, calls, calls / 60.0, 0, 0.0, 12.0, 8.0);
    }

    private List<Edge> edges() {
        return List.of(
                edge(TopologyService.serviceNode(orders), TopologyService.serviceNode(inventory), 600),
                edge(TopologyService.serviceNode(orders), "database:postgresql/orders", 1200),
                edge(TopologyService.serviceNode(invoices), "external:api.stripe.com", 30),
                edge(TopologyService.serviceNode(orders), TopologyService.serviceNode(invoices), 50),
                edge(TopologyService.serviceNode(deleted), TopologyService.serviceNode(orders), 5));
    }

    @Test
    void wholeOrganizationKeepsEveryLiveServiceAndDropsDeletedCallers() {
        DependencyMap map = TopologyService.assemble(FROM, TO, services(), others(), edges(), null, null);
        assertThat(map.edges()).hasSize(4);
        assertThat(map.edges().get(0).target()).as("busiest first").isEqualTo("database:postgresql/orders");
        assertThat(map.nodes()).extracting(Node::name)
                .containsExactly("orders", "inventory", "invoices", "idle", "orders", "api.stripe.com");
    }

    @Test
    void aProjectKeepsItsOwnCallsAndCallsIntoIt() {
        DependencyMap map = TopologyService.assemble(FROM, TO, services(), others(), edges(), billing, null);
        assertThat(map.edges()).extracting(Edge::target)
                .containsExactly(TopologyService.serviceNode(invoices), "external:api.stripe.com");
        assertThat(map.nodes()).extracting(Node::name).containsExactly("orders", "invoices", "api.stripe.com");
    }

    @Test
    void aServiceKeepsOnlyItsCallersAndCallees() {
        DependencyMap map = TopologyService.assemble(FROM, TO, services(), others(), edges(), null, invoices);
        assertThat(map.edges()).extracting(Edge::calls).containsExactly(50L, 30L);
        assertThat(map.nodes()).extracting(Node::name).containsExactly("orders", "invoices", "api.stripe.com");
        DependencyMap quiet = TopologyService.assemble(FROM, TO, services(), others(), edges(), null, idle);
        assertThat(quiet.edges()).hasSize(0);
        assertThat(quiet.nodes()).extracting(Node::name).containsExactly("idle");
    }

    @Test
    void anUnknownServiceIsNotFound() {
        assertThatThrownBy(() -> TopologyService.assemble(FROM, TO, services(), others(), edges(), null, deleted))
                .isInstanceOf(ApiException.class);
    }
}
