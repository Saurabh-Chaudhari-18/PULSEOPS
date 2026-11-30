package com.pulseops.rca.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.pulseops.rca.service.RcaSignals.Api;
import com.pulseops.rca.service.RcaSignals.Database;
import com.pulseops.rca.service.RcaSignals.Dependency;
import com.pulseops.rca.service.RcaSignals.DeploymentFact;
import com.pulseops.rca.service.RcaSignals.LogPattern;
import com.pulseops.rca.service.RcaSignals.Pair;
import com.pulseops.rca.service.RcaSignals.Pool;
import com.pulseops.rca.service.RcaSignals.Runtime;
import com.pulseops.rca.service.RcaSignals.ServiceSignals;
import com.pulseops.rca.service.RcaSignals.Signals;
import com.pulseops.rca.service.RcaSignals.Statement;
import com.pulseops.rca.service.RootCauseRules.Hypothesis;

import org.junit.jupiter.api.Test;

class RootCauseRulesTest {

    private static final Instant T = Instant.parse("2026-11-24T08:30:00Z");

    private static Api api(double rpsNow, double rpsBase, double errNow, double errBase, double p95Now, double p95Base) {
        return new Api((long) (rpsNow * 600), (long) (rpsBase * 600), Pair.of(rpsNow, rpsBase), Pair.of(errNow, errBase),
                Pair.of(p95Now, p95Base), Pair.of(p95Now / 2, p95Base / 2));
    }

    private static ServiceSignals service(Api api, Database db, Pool pool, Runtime rt, List<Dependency> deps,
                                          List<LogPattern> logs) {
        return new ServiceSignals(UUID.randomUUID(), "order-service", api, db, pool, rt, deps, logs, List.of("t-slow"),
                List.of("t-error"));
    }

    private static List<Hypothesis> evaluate(ServiceSignals s) {
        return RootCauseRules.evaluate(new Signals(T, T.plusSeconds(600), T.minusSeconds(1800), List.of(), List.of(s)));
    }

    private static Database slowDb() {
        return new Database(600, Pair.of(1514.0, 1.2), Pair.of(0.0, 0.0), 0, 590, 0.97,
                new Statement("SELECT PULSE_SLEEP(?)", null, 600, Pair.of(1515.5, 1.0), 0.99, "abc"), List.of());
    }

    /** The live slow-database test of 2026-11-24, as signals. */
    @Test
    void slowDatabaseRanksFirstWithItsStatement() {
        List<Hypothesis> found = evaluate(service(api(1.0, 1.0, 0, 0, 1518, 4.7), slowDb(), new Pool(2.0, 10.0, 0.0),
                null, List.of(), List.of()));
        Hypothesis top = found.get(0);
        assertThat(top.code()).isEqualTo("slow_database");
        assertThat(top.confidence()).isEqualTo(0.85);
        assertThat(top.evidence().get("operation")).isEqualTo("SELECT PULSE_SLEEP(?)");
        assertThat(top.observations().get(0)).isEqualTo("Database p95 rose to 1.51 s from 1.2 ms (×1262).");
        assertThat(top.confidence() <= RootCauseRules.MAX_CONFIDENCE).isEqualTo(true);
        assertThat(found.stream().noneMatch(h -> h.code().equals("pool_exhaustion"))).isEqualTo(true);
    }

    @Test
    void slowerDatabaseWithoutSlowerRequestsIsDoubted() {
        Hypothesis h = RootCauseRules.slowDatabase(service(api(1.0, 1.0, 0, 0, 40, 40), slowDb(), null, null, List.of(),
                List.of()));
        assertThat(h.against().size()).isEqualTo(1);
        assertThat(h.confidence() < 0.85).isEqualTo(true);
    }

    @Test
    void saturatedPoolWithWaitingRequests() {
        Hypothesis h = evaluate(service(api(5, 5, 0.06, 0, 2200, 80), null, new Pool(10.0, 10.0, 7.0), null,
                List.of(), List.of())).get(0);
        assertThat(h.code()).isEqualTo("pool_exhaustion");
        assertThat(h.confidence()).isEqualTo(0.8);
    }

    @Test
    void newErrorMessageExplainsServerErrors() {
        LogPattern pattern = new LogPattern("payment declined <n>", "Payment declined: limit 100000", "ERROR", 40, 0, "tr1");
        List<Hypothesis> found = evaluate(service(api(2, 2, 0.2, 0.0, 30, 30), null, null, null, List.of(),
                List.of(pattern)));
        Hypothesis h = found.get(0);
        assertThat(h.code()).isEqualTo("application_errors");
        assertThat(h.title()).isEqualTo("Application error: Payment declined: limit 100000");
        assertThat(h.evidence().get("traceIds")).isEqualTo(List.of("tr1"));
        assertThat(h.confidence()).isEqualTo(0.6);
    }

    @Test
    void failingDependencyOutranksGenericErrors() {
        Dependency inventory = new Dependency("GET", 100, 60, Pair.of(30.0, 25.0), "t1");
        List<Hypothesis> found = evaluate(service(api(2, 2, 0.3, 0.0, 50, 40), null, null, null, List.of(inventory),
                List.of()));
        assertThat(found.get(0).code()).isEqualTo("failing_dependency");
        // Generic "errors in the application" is demoted below the cut-off once a cause is found.
        assertThat(found.stream().noneMatch(h -> h.code().equals("application_errors"))).isEqualTo(true);
    }

    @Test
    void slowDependencyWhenTheDatabaseIsFine() {
        Dependency inventory = new Dependency("GET /inventory", 300, 0, Pair.of(1500.0, 40.0), "slow1");
        Database fine = new Database(300, Pair.of(2.0, 2.0), Pair.of(0.0, 0.0), 0, 0, 0.01, null, List.of());
        Hypothesis h = evaluate(service(api(2, 2, 0, 0, 1600, 60), fine, null, null, List.of(inventory), List.of())).get(0);
        assertThat(h.code()).isEqualTo("slow_dependency");
        assertThat(h.confidence()).isEqualTo(0.7);
        assertThat(h.evidence().get("traceIds")).isEqualTo(List.of("slow1"));
    }

    @Test
    void trafficSurgeAndCpu() {
        Hypothesis h = evaluate(service(api(40, 10, 0.0, 0.0, 900, 100), null, null, new Runtime(0.95, 0.5), List.of(),
                List.of())).get(0);
        assertThat(h.code()).isEqualTo("traffic_surge");
        assertThat(h.confidence()).isEqualTo(0.65);
    }

    @Test
    void trafficDrop() {
        Hypothesis h = evaluate(service(api(0, 3, 0, 0, 0, 30), null, null, null, List.of(), List.of())).get(0);
        assertThat(h.code()).isEqualTo("traffic_drop");
        assertThat(h.confidence()).isEqualTo(0.6);
    }

    @Test
    void nothingStandsOutGivesALowConfidenceFallback() {
        List<Hypothesis> found = evaluate(service(api(1, 1, 0, 0, 30, 30), null, null, null, List.of(), List.of()));
        assertThat(found.size()).isEqualTo(1);
        assertThat(found.get(0).code()).isEqualTo("undetermined");
        assertThat(found.get(0).confidence()).isEqualTo(0.15);
    }

    @Test
    void unknownBaselineIsNotTreatedAsZero() {
        Pair p = Pair.of(50.0, null);
        assertThat(p.rose(2, 100)).isEqualTo(false);
        assertThat(p.ratio()).isNull();
        assertThat(Pair.of(null, 3.0).rose(1.1, 0)).isEqualTo(false);
        assertThat(Pair.of(0.4, 3.0).fell(0.5, 0.2)).isEqualTo(true);
    }

    // ---------------------------------------------------------------- recent deployment (ADR-031)

    private static ServiceSignals withDeployments(Api api, List<LogPattern> logs, DeploymentFact... deployments) {
        return new ServiceSignals(UUID.randomUUID(), "order-service", api, null, null, null, List.of(), logs,
                List.of("t-slow"), List.of("t-error"), List.of(deployments));
    }

    private static DeploymentFact deployed(String version, String previous, Instant at, String source) {
        return new DeploymentFact(version, previous, at, source, "production", "a1b2c3d4e5f6a7b8");
    }

    @Test
    void aDeploymentJustBeforeNewErrorsIsAHypothesisWithItsVersions() {
        ServiceSignals s = withDeployments(api(1.0, 1.0, 0.08, 0.001, 50, 45),
                List.of(new LogPattern("npe", "NullPointerException in CheckoutService", "ERROR", 40, 0, "t-error")),
                deployed("1.4.2", "1.4.1", T.minusSeconds(360), "api"));

        Hypothesis h = RootCauseRules.recentDeployment(s, T);

        assertThat(h.code()).isEqualTo("recent_deployment");
        assertThat(h.title()).isEqualTo("Deployment of version 1.4.2");
        assertThat(h.confidence()).isEqualTo(0.65);
        assertThat(h.summary()).isEqualTo(
                "order-service started running version 1.4.2 (previously 1.4.1) 6 minutes before the problem began.");
        assertThat(h.observations().get(0))
                .isEqualTo("Version 1.4.2 was deployed at 08:24 UTC, 6 minutes before the problem began.");
        assertThat(h.evidence().get("previousVersion")).isEqualTo("1.4.1");
        assertThat(h.evidence().get("commitSha")).isEqualTo("a1b2c3d4e5f6a7b8");
        assertThat(h.evidence().get("traceIds")).isEqualTo(List.of("t-error"));
        assertThat(h.steps().get(1)).isEqualTo("Roll back to 1.4.1 if the impact is serious and the change is not clearly safe.");
        assertThat(evaluate(s).stream().anyMatch(x -> x.code().equals("recent_deployment"))).isEqualTo(true);
    }

    @Test
    void aDetectedVersionIsDescribedAsFirstReported() {
        Hypothesis h = RootCauseRules.recentDeployment(withDeployments(api(1.0, 1.0, 0, 0, 900, 40), List.of(),
                deployed("2.0.0", null, T.plusSeconds(120), "detected")), T);
        assertThat(h.observations().get(0))
                .isEqualTo("Version 2.0.0 was first reported by the service at 08:32 UTC, around the time the problem began.");
        assertThat(h.confidence()).isEqualTo(0.55);
        assertThat(h.evidence().get("traceIds")).isEqualTo(List.of("t-slow"));
    }

    @Test
    void aDeploymentWithoutMeasurableEffectIsWeak() {
        Hypothesis h = RootCauseRules.recentDeployment(withDeployments(api(1.0, 1.0, 0, 0, 40, 40), List.of(),
                deployed("1.4.2", "1.4.1", T.minusSeconds(1800), "manual")), T);
        assertThat(h.confidence()).isEqualTo(0.2);
        assertThat(h.against()).contains("This service's errors and latency did not change measurably.");
    }

    @Test
    void aTrafficChangeAtTheSameTimeWeakensTheDeploymentExplanation() {
        Hypothesis h = RootCauseRules.recentDeployment(withDeployments(api(3.0, 1.0, 0.08, 0.001, 50, 45), List.of(),
                deployed("1.4.2", "1.4.1", T.minusSeconds(360), "api")), T);
        assertThat(h.confidence()).isEqualTo(0.45);
        assertThat(h.against()).contains("Traffic also changed sharply, which can cause this on its own.");
    }

    @Test
    void deploymentsLongBeforeOrWellAfterTheStartAreIgnored() {
        Api api = api(1.0, 1.0, 0.08, 0.001, 50, 45);
        assertThat(RootCauseRules.recentDeployment(withDeployments(api, List.of(),
                deployed("1.4.2", "1.4.1", T.minusSeconds(7200), "api")), T)).isNull();
        assertThat(RootCauseRules.recentDeployment(withDeployments(api, List.of(),
                deployed("1.4.3", "1.4.2", T.plusSeconds(1800), "api")), T)).isNull();
        assertThat(RootCauseRules.recentDeployment(withDeployments(api, List.of()), T)).isNull();
    }
}
