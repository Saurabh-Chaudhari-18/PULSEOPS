package com.pulseops.replay.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.pulseops.replay.service.ReplayEngine.Detected;
import com.pulseops.replay.service.ReplayEngine.Group;
import com.pulseops.replay.service.ReplayEngine.Tracked;

import org.junit.jupiter.api.Test;

class ReplayEngineTest {

    static final UUID SHOP = UUID.randomUUID();
    static final UUID MOBILE = UUID.randomUUID();
    static final UUID PAYMENTS = UUID.randomUUID();
    static final UUID ORDERS = UUID.randomUUID();
    static final UUID BFF = UUID.randomUUID();
    static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    static Instant minute(int n) {
        return T0.plus(Duration.ofMinutes(n));
    }

    static Detected finding(UUID project, UUID service, String name, String metric, String severity, int minute,
                            double score) {
        return new Detected(project, service, name, metric, "service", "spike", severity, 900.0, 20.0, score,
                metric + " is unusual", minute(minute - 5), minute(minute), Map.of("detector", "test"));
    }

    @Test
    void aRepeatedFindingMergesIntoOneAnomalyLikeLiveDetection() {
        ReplayEngine engine = new ReplayEngine(Duration.ofMinutes(10));
        engine.step(minute(1), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "medium", 1, 5)));
        engine.step(minute(2), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "critical", 2, 3)));
        engine.step(minute(3), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "low", 3, 4)));

        assertThat(engine.anomalies()).hasSize(1);
        Tracked a = engine.anomalies().get(0);
        assertThat(a.detectedAt).as("first seen at the replayed minute, not the clock").isEqualTo(minute(1));
        assertThat(a.lastSeenAt).isEqualTo(minute(3));
        assertThat(a.occurrences).isEqualTo(3);
        assertThat(a.severity).as("the worst severity is kept").isEqualTo("critical");
        assertThat(a.score).as("the highest score is kept").isEqualTo(5);
        assertThat(a.windowStart).isEqualTo(minute(-4));
        assertThat(a.windowEnd).isEqualTo(minute(3));
        assertThat(a.endedAt).isNull();
    }

    @Test
    void oneLowOrMediumAnomalyStaysAnAnomaly() {
        ReplayEngine engine = new ReplayEngine(Duration.ofMinutes(10));
        engine.step(minute(1), List.of(finding(SHOP, ORDERS, "order-service", "request_rate", "medium", 1, 4)));
        assertThat(engine.incidents()).isEmpty();
        assertThat(engine.anomalies().get(0).group).isNull();
    }

    @Test
    void aHighAnomalyOpensAnIncidentAndLaterOnesOfTheProjectJoinIt() {
        ReplayEngine engine = new ReplayEngine(Duration.ofMinutes(10));
        engine.step(minute(1), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "high", 1, 9)));
        engine.step(minute(4), List.of(finding(SHOP, ORDERS, "order-service", "error_rate", "medium", 4, 4),
                finding(MOBILE, BFF, "mobile-bff", "request_rate", "low", 4, 2)));

        assertThat(engine.incidents()).as("another application's lone low anomaly opens nothing").hasSize(1);
        Group incident = engine.incidents().get(0);
        assertThat(incident.startedAt).isEqualTo(minute(1));
        assertThat(incident.anomalies).extracting(t -> t.serviceName).containsExactly("payment-service", "order-service");
        assertThat(incident.severity()).isEqualTo("high");
        assertThat(incident.title()).isEqualTo("Error rate increase on payment-service and order-service with slow database");
        assertThat(incident.firstWindowStart()).isEqualTo(minute(-4));
    }

    @Test
    void twoAnomaliesTogetherOpenAnIncident() {
        ReplayEngine engine = new ReplayEngine(Duration.ofMinutes(10));
        engine.step(minute(1), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "low", 1, 2),
                finding(SHOP, PAYMENTS, "payment-service", "response_latency", "medium", 1, 3)));
        assertThat(engine.incidents()).hasSize(1);
        assertThat(engine.incidents().get(0).anomalies).hasSize(2);
    }

    @Test
    void anomaliesEndWhenNotSeenAndTheIncidentEndsWithThem() {
        ReplayEngine engine = new ReplayEngine(Duration.ofMinutes(10));
        engine.step(minute(1), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "high", 1, 9)));
        engine.step(minute(5), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "high", 5, 9)));
        for (int m = 6; m <= 15; m++) {
            engine.step(minute(m), List.of());
        }
        assertThat(engine.anomalies().get(0).endedAt).as("still within resolveAfter at minute 15").isNull();
        engine.step(minute(16), List.of());
        assertThat(engine.anomalies().get(0).endedAt).isEqualTo(minute(16));
        assertThat(engine.incidents().get(0).endedAt).isEqualTo(minute(16));

        // The same problem later is a new anomaly and a new incident, as in live detection.
        engine.step(minute(30), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "high", 30, 9)));
        assertThat(engine.anomalies()).hasSize(2);
        assertThat(engine.incidents()).hasSize(2);
        assertThat(engine.incidents().get(1).startedAt).isEqualTo(minute(30));
        assertThat(engine.incidents().get(1).endedAt).isNull();
    }

    @Test
    void anIncidentStaysOpenWhileAnyOfItsAnomaliesIsActive() {
        ReplayEngine engine = new ReplayEngine(Duration.ofMinutes(10));
        engine.step(minute(1), List.of(finding(SHOP, PAYMENTS, "payment-service", "db_duration", "high", 1, 9)));
        engine.step(minute(8), List.of(finding(SHOP, ORDERS, "order-service", "error_rate", "high", 8, 9)));
        for (int m = 9; m <= 14; m++) {
            engine.step(minute(m), List.of(finding(SHOP, ORDERS, "order-service", "error_rate", "high", m, 9)));
        }
        assertThat(engine.anomalies().get(0).endedAt).isEqualTo(minute(12));
        assertThat(engine.incidents()).hasSize(1);
        assertThat(engine.incidents().get(0).endedAt).as("order-service is still unusual").isNull();
    }
}
