package com.pulseops.processing.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ServiceReleaseTest {

    @Test
    void readsVersionEnvironmentAndCommitFromOpenTelemetryResource() {
        ServiceRelease r = ServiceRelease.fromResource(Map.of("service.name", "orders", "service.version", " 1.4.2 ",
                "deployment.environment.name", "production", "vcs.ref.head.revision", "A1B2C3D4E5F6"));
        assertThat(r).isEqualTo(new ServiceRelease("1.4.2", "production", "a1b2c3d4e5f6"));
    }

    @Test
    void fallsBackToTheOlderEnvironmentAttributeAndIgnoresBadCommits() {
        ServiceRelease r = ServiceRelease.fromResource(Map.of("service.version", "2.0", "deployment.environment",
                "staging", "vcs.ref.head.revision", "main"));
        assertThat(r).isEqualTo(new ServiceRelease("2.0", "staging", null));
    }

    @Test
    void noVersionMeansNoRelease() {
        assertThat(ServiceRelease.fromResource(Map.of("service.name", "orders"))).isNull();
        Map<String, Object> blank = new HashMap<>();
        blank.put("service.version", " \t ");
        assertThat(ServiceRelease.fromResource(blank)).isNull();
        assertThat(ServiceRelease.fromResource(null)).isNull();
    }

    @Test
    void cleaningRemovesControlCharactersAndTruncates() {
        assertThat(ServiceRelease.clean("1.0\u0000​-rc\n1", 128)).isEqualTo("1.0-rc 1");
        assertThat(ServiceRelease.clean("x".repeat(200), 128)).hasSize(128);
    }
}
