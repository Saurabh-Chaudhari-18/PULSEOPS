package com.pulseops.slo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;

import com.pulseops.common.error.ApiException;
import com.pulseops.slo.service.SloMath.Counts;
import com.pulseops.slo.service.SloMath.Status;

import org.junit.jupiter.api.Test;

class SloMathTest {

    private static String rejection(Runnable r) {
        try {
            r.run();
            return null;
        } catch (ApiException e) {
            return e.code();
        }
    }

    @Test
    void sliAndBudgetFollowTheDefinitions() {
        Counts c = new Counts(1_000_000, 400);                    // 99.96% good
        assertThat(SloMath.sli(c)).isCloseTo(0.9996, within(1e-9));
        assertThat(SloMath.budget(99.9)).isCloseTo(0.001, within(1e-12));
        // 1000 bad requests allowed, 400 used: 60% of the budget is left.
        assertThat(SloMath.budgetRemaining(c, 99.9)).isCloseTo(0.6, within(1e-9));
        assertThat(SloMath.badRequestsLeft(c, 99.9)).isEqualTo(600);
        // 0.04% bad against a 0.1% budget: spending at 0.4× the sustainable rate.
        assertThat(SloMath.burnRate(c, 99.9)).isCloseTo(0.4, within(1e-9));
    }

    @Test
    void anOverspentBudgetGoesNegativeAndNothingIsLeft() {
        Counts c = new Counts(10_000, 30);                        // budget at 99.9%: 10 bad requests
        assertThat(SloMath.budgetRemaining(c, 99.9)).isCloseTo(-2.0, within(1e-9));
        assertThat(SloMath.badRequestsLeft(c, 99.9)).isZero();
        assertThat(SloMath.status(c, 99.9, 0.0, 0.0)).isEqualTo(Status.BREACHED);
    }

    @Test
    void withoutRequestsThereIsNoVerdict() {
        assertThat(SloMath.sli(Counts.NONE)).isNull();
        assertThat(SloMath.budgetRemaining(Counts.NONE, 99)).isNull();
        assertThat(SloMath.burnRate(Counts.NONE, 99)).isNull();
        assertThat(SloMath.status(Counts.NONE, 99, null, null)).isEqualTo(Status.NO_DATA);
    }

    @Test
    void badCountsAreClampedToValid() {
        Counts c = new Counts(10, 25);
        assertThat(c.bad()).isEqualTo(10);
        assertThat(new Counts(-5, -1)).isEqualTo(Counts.NONE);
        assertThat(new Counts(3, 1).plus(new Counts(7, 2))).isEqualTo(new Counts(10, 3));
    }

    @Test
    void statusWarnsOnLowBudgetOrFastBurn() {
        Counts plenty = new Counts(100_000, 10);                  // 90% of a 99.9% budget left
        assertThat(SloMath.status(plenty, 99.9, 1.0, 1.0)).isEqualTo(Status.HEALTHY);
        assertThat(SloMath.status(plenty, 99.9, 14.4, 1.0)).isEqualTo(Status.AT_RISK);
        assertThat(SloMath.status(plenty, 99.9, 2.0, 6.0)).isEqualTo(Status.AT_RISK);
        Counts low = new Counts(100_000, 80);                     // 20% left
        assertThat(SloMath.status(low, 99.9, 0.0, 0.0)).isEqualTo(Status.AT_RISK);
        assertThat(Status.AT_RISK.code()).isEqualTo("at_risk");
    }

    @Test
    void timeToExhaustionScalesWithWindowAndBurn() {
        // Half the budget left, burning at 2× on a 30-day window: 0.5 × 720 h / 2 = 180 h.
        assertThat(SloMath.timeToExhaustion(0.5, 2.0, 30)).isEqualTo(Duration.ofHours(180));
        assertThat(SloMath.timeToExhaustion(0.5, 0.0, 30)).isNull();
        assertThat(SloMath.timeToExhaustion(-0.1, 3.0, 30)).isNull();
        assertThat(SloMath.timeToExhaustion(null, 3.0, 30)).isNull();
    }

    @Test
    void latencyThresholdsMustBeHistogramBounds() {
        assertThat(SloMath.fastBuckets(1)).isEqualTo(1);
        assertThat(SloMath.fastBuckets(500)).isEqualTo(13);
        assertThat(SloMath.fastBuckets(60_000)).isEqualTo(SloMath.LATENCY_THRESHOLDS.size());
        assertThat(rejection(() -> SloMath.fastBuckets(450))).isEqualTo("INVALID_THRESHOLD");
    }

    @Test
    void targetsAndWindowsAreValidated() {
        assertThat(rejection(() -> SloMath.validateTarget(99.9))).isNull();
        assertThat(rejection(() -> SloMath.validateTarget(99.999))).isNull();
        assertThat(rejection(() -> SloMath.validateTarget(100.0))).isEqualTo("INVALID_TARGET");
        assertThat(rejection(() -> SloMath.validateTarget(49.0))).isEqualTo("INVALID_TARGET");
        assertThat(rejection(() -> SloMath.validateTarget(99.9995))).isEqualTo("INVALID_TARGET");
        assertThat(rejection(() -> SloMath.validateTarget(null))).isEqualTo("INVALID_TARGET");
        assertThat(rejection(() -> SloMath.validateWindow(28))).isNull();
        assertThat(rejection(() -> SloMath.validateWindow(31))).isEqualTo("INVALID_WINDOW");
    }

    @Test
    void objectivesReadAsSentences() {
        assertThat(SloMath.describe("availability", 99.9, null)).isEqualTo("99.9% of requests succeed (no 5xx)");
        assertThat(SloMath.describe("latency", 95, 500.0)).isEqualTo("95% of requests finish within 500 ms");
        assertThat(SloMath.describe("latency", 99, 1500.0)).isEqualTo("99% of requests finish within 1.5 s");
        assertThat(SloMath.describe("latency", 99.95, 2000.0)).isEqualTo("99.95% of requests finish within 2 s");
    }
}
