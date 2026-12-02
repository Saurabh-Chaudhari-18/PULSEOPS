package com.pulseops.retention.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.error.ApiException;
import com.pulseops.retention.service.RetentionPolicy.DataType;

import org.junit.jupiter.api.Test;

class RetentionPolicyTest {

    private static final PulseOpsProperties.Retention SETTINGS =
            new PulseOpsProperties.Retention(true, Duration.ofHours(1), 7, 30, 365, 5000);

    @Test
    void defaultsFollowTheGroup() {
        assertThat(RetentionPolicy.defaultDays(DataType.APPLICATION_LOGS, SETTINGS)).isEqualTo(7);
        assertThat(RetentionPolicy.defaultDays(DataType.API_METRICS, SETTINGS)).isEqualTo(30);
        assertThat(RetentionPolicy.defaultDays(DataType.METRIC_POINTS, SETTINGS)).isEqualTo(30);
        assertThat(RetentionPolicy.defaultDays(DataType.ALERT_HISTORY, SETTINGS)).isEqualTo(365);
        assertThat(RetentionPolicy.defaultDays(DataType.ERROR_ISSUE_COUNTS, SETTINGS)).isEqualTo(30);
        assertThat(RetentionPolicy.defaultDays(DataType.ERROR_ISSUES, SETTINGS)).isEqualTo(365);
        assertThat(DataType.ERROR_ISSUES.deleteSql()).contains("last_seen_at < ?");
    }

    @Test
    void deletesAreScopedBatchedAndSpareIncidentEvidence() {
        String anomalies = DataType.ANOMALIES.deleteSql();
        assertThat(anomalies).contains("organization_id = ?");
        assertThat(anomalies).contains("LIMIT ?");
        assertThat(anomalies).contains("status IN ('resolved', 'dismissed')");
        assertThat(anomalies).contains("NOT EXISTS (SELECT 1 FROM incident_anomalies");
        assertThat(DataType.ALERT_HISTORY.deleteSql()).contains("state = 'resolved'");
        assertThat(DataType.DISTRIBUTED_TRACES.deleteSql()).contains("start_time < ?");
    }

    @Test
    void validatesInput() {
        assertThat(DataType.of(" Application_Logs ")).isEqualTo(DataType.APPLICATION_LOGS);
        String code = null;
        try {
            DataType.of("users");
        } catch (ApiException e) {
            code = e.code();
        }
        assertThat(code).isEqualTo("INVALID_DATA_TYPE");
        code = null;
        try {
            RetentionPolicy.validateDays(0);
        } catch (ApiException e) {
            code = e.code();
        }
        assertThat(code).isEqualTo("INVALID_RETENTION");
        RetentionPolicy.validateDays(3650);
    }
}
