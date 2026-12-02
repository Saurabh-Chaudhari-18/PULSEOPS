package com.pulseops.alert.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulseops.alert.service.AlertMetrics.Metric;
import com.pulseops.common.error.ApiException;

import org.junit.jupiter.api.Test;

class AlertMetricsTest {

    private static String rejection(Metric m, String op, Double threshold) {
        try {
            AlertMetrics.validate(m, op, threshold);
            return null;
        } catch (ApiException e) {
            return e.code();
        }
    }

    @Test
    void validatesThresholdsPerUnit() {
        assertThat(rejection(Metric.ERROR_RATE, "gt", 5.0)).isNull();
        assertThat(rejection(Metric.ERROR_RATE, "gt", 150.0)).isEqualTo("INVALID_THRESHOLD");
        assertThat(rejection(Metric.P95_LATENCY, "gte", 1000.0)).isNull();
        assertThat(rejection(Metric.P95_LATENCY, "above", 1000.0)).isEqualTo("INVALID_OPERATOR");
        assertThat(rejection(Metric.REQUEST_RATE, "lt", -1.0)).isEqualTo("INVALID_THRESHOLD");
        assertThat(rejection(Metric.AVAILABILITY, "lt", null)).isEqualTo("INVALID_THRESHOLD");
        assertThat(rejection(Metric.SERVICE_UNAVAILABLE, null, null)).isNull();
        assertThat(rejection(Metric.INCIDENT_OPENED, null, null)).isNull();
    }

    @Test
    void unknownMetricIsRejected() {
        try {
            Metric.of("cpu");
            assertThat("accepted").isEqualTo("rejected");
        } catch (ApiException e) {
            assertThat(e.code()).isEqualTo("INVALID_METRIC");
        }
        assertThat(Metric.of("p99_latency")).isEqualTo(Metric.P99_LATENCY);
    }

    @Test
    void comparesWithEachOperator() {
        assertThat(AlertMetrics.breached(5.0, "gt", 5)).isEqualTo(false);
        assertThat(AlertMetrics.breached(5.0, "gte", 5)).isEqualTo(true);
        assertThat(AlertMetrics.breached(98.9, "lt", 99)).isEqualTo(true);
        assertThat(AlertMetrics.breached(99.0, "lte", 99)).isEqualTo(true);
        assertThat(AlertMetrics.breached(99.5, "lt", 99)).isEqualTo(false);
    }

    @Test
    void describesInPlainWords() {
        assertThat(AlertMetrics.describe(Metric.ERROR_RATE, 7.4, "gt", 5, 300, "order-service"))
                .isEqualTo("Server error rate 7.4% > 5% over 5 min on order-service");
        assertThat(AlertMetrics.describe(Metric.P95_LATENCY, 1518.3, "gte", 1000, 3600, "api"))
                .isEqualTo("p95 latency 1518 ms ≥ 1000 ms over 1 h on api");
        assertThat(AlertMetrics.describeRecovered(Metric.ERROR_RATE, 0.4, "gt", 5, "api"))
                .isEqualTo("Server error rate back to 0.4% (alert at > 5%) on api");
        assertThat(AlertMetrics.format(Metric.REQUEST_RATE, 0.05)).isEqualTo("3.0 req/min");
        assertThat(AlertMetrics.window(90)).isEqualTo("90 s");
    }

    @Test
    void burnRateRulesHaveTheirOwnUnitAndWords() {
        assertThat(rejection(Metric.SLO_BURN_RATE, "gte", 14.4)).isNull();
        assertThat(rejection(Metric.SLO_BURN_RATE, "gte", 0.0)).isEqualTo("INVALID_THRESHOLD");
        assertThat(rejection(Metric.SLO_BURN_RATE, "gte", 5000.0)).isEqualTo("INVALID_THRESHOLD");
        assertThat(Metric.of("slo_burn_rate")).isEqualTo(Metric.SLO_BURN_RATE);
        assertThat(AlertMetrics.format(Metric.SLO_BURN_RATE, 16.24)).isEqualTo("16.2×");
        assertThat(AlertMetrics.describeBurn("Checkout availability", 16.24, "gte", 14.4, 3600))
                .isEqualTo("SLO \"Checkout availability\" burns its error budget 16.2× too fast over 1 h (alert at ≥ 14.4×)");
        assertThat(AlertMetrics.describeBurnRecovered("Checkout availability", 0.8, "gte", 14.4))
                .isEqualTo("SLO \"Checkout availability\" burn rate back to 0.8× (alert at ≥ 14.4×)");
    }

    @Test
    void theShortBurnWindowIsATwelfthOfTheRuleWindow() {
        assertThat(AlertMetrics.shortBurnWindow(3600)).isEqualTo(300);
        assertThat(AlertMetrics.shortBurnWindow(21_600)).isEqualTo(1800);
        assertThat(AlertMetrics.shortBurnWindow(600)).isEqualTo(300);
        assertThat(AlertMetrics.shortBurnWindow(86_400)).isEqualTo(7200);
    }
}
