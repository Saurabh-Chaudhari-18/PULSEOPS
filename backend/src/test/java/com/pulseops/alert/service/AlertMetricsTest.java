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
}
