package com.pulseops.rca.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class TfIdfTest {

    @Test
    void ranksTheIncidentWithTheSameProblemFirst() {
        Map<String, String> past = new LinkedHashMap<>();
        past.put("db", "Latency increase on order-service (database slower) db_duration response_latency "
                + "Slow database queries slow_database fixed missing index on orders.customer_id");
        past.put("errors", "Error rate increase on payment-service error_rate Application error: card declined");
        past.put("traffic", "Traffic drop on gateway request_rate traffic_drop load balancer misconfigured");
        List<TfIdf.Match> m = TfIdf.rank("Latency increase on order-service with slow database db_duration "
                + "slow_database SELECT orders", past, 0.1, 3);
        assertThat(m.get(0).id()).isEqualTo("db");
        assertThat(m.get(0).similarity() > 0.4).isEqualTo(true);
        assertThat(m.get(0).sharedTerms().contains("slow_database")).isEqualTo(true);
        assertThat(m.stream().noneMatch(x -> x.id().equals("traffic"))).isEqualTo(true);
    }

    @Test
    void tokensDropNumbersStopWordsAndPunctuation() {
        assertThat(TfIdf.tokens("The p95 is 1514 ms, far above usual!")).isEqualTo(List.of("p95"));
        assertThat(TfIdf.tokens(null)).isEqualTo(List.of());
    }

    @Test
    void emptyHistoryHasNoMatches() {
        assertThat(TfIdf.rank("anything", Map.of(), 0.1, 3)).isEqualTo(List.of());
    }
}
