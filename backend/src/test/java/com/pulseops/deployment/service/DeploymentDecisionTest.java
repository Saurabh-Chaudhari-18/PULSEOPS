package com.pulseops.deployment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import com.pulseops.common.error.ValidationFailedException;
import com.pulseops.deployment.service.DeploymentService.Action;
import com.pulseops.deployment.service.DeploymentService.DeploymentInput;
import com.pulseops.deployment.service.DeploymentService.Known;
import com.pulseops.deployment.service.DeploymentService.Valid;
import org.junit.jupiter.api.Test;

class DeploymentDecisionTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private static Known known(String version, String deployedAgo, String seenAgo) {
        return new Known(UUID.randomUUID(), version, NOW.minus(java.time.Duration.parse(deployedAgo)),
                seenAgo == null ? null : NOW.minus(java.time.Duration.parse(seenAgo)));
    }

    @Test
    void aVersionNeverSeenBeforeIsANewDeployment() {
        assertThat(DeploymentService.decide(null, null, NOW)).isEqualTo(Action.INSERT);
        assertThat(DeploymentService.decide(known("1.0", "PT48H", "PT1M"), null, NOW)).isEqualTo(Action.INSERT);
    }

    @Test
    void theCurrentVersionIsOnlyTouchedEvenAfterIdlingForDays() {
        Known current = known("1.0", "PT240H", "PT72H");
        assertThat(DeploymentService.decide(current, current, NOW)).isEqualTo(Action.TOUCH);
    }

    @Test
    void theOldVersionStillReportingDuringARollingUpdateIsNotADeployment() {
        Known newer = known("2.0", "PT10M", "PT1M");
        Known older = known("1.0", "PT48H", "PT4M");
        assertThat(DeploymentService.decide(newer, older, NOW)).isEqualTo(Action.TOUCH);
    }

    @Test
    void anOldVersionComingBackAfterAnHourIsARollback() {
        Known newer = known("2.0", "PT3H", "PT1M");
        Known older = known("1.0", "PT48H", "PT2H");
        assertThat(DeploymentService.decide(newer, older, NOW)).isEqualTo(Action.INSERT);
    }

    @Test
    void anAnnouncedDeploymentIsConfirmedByItsFirstTelemetry() {
        Known announced = known("2.0", "PT3M", null);
        Known running = known("1.0", "PT48H", "PT1M");
        // The announced row is newest, so it is the service's current one.
        assertThat(DeploymentService.decide(announced, announced, NOW)).isEqualTo(Action.TOUCH);
        // An announcement from earlier today that is not the newest row: still matched within a day.
        assertThat(DeploymentService.decide(running, known("2.0", "PT20H", null), NOW)).isEqualTo(Action.TOUCH);
        // An announcement older than a day no longer matches: telemetry means a new deployment.
        assertThat(DeploymentService.decide(running, known("2.0", "PT30H", null), NOW)).isEqualTo(Action.INSERT);
    }

    @Test
    void inputIsCleanedAndDefaultsToNow() {
        Valid v = DeploymentService.validate(new DeploymentInput("  v1.4.2\n", " production ", "  Fix checkout  ",
                "ABCDEF1234", null), NOW);
        assertThat(v.version()).isEqualTo("v1.4.2");
        assertThat(v.environment()).isEqualTo("production");
        assertThat(v.description()).isEqualTo("Fix checkout");
        assertThat(v.commitSha()).isEqualTo("abcdef1234");
        assertThat(v.deployedAt()).isEqualTo(NOW);
    }

    @Test
    void invalidInputIsRejectedWithEveryProblem() {
        assertThatThrownBy(() -> DeploymentService.validate(new DeploymentInput(" ", null, "x".repeat(1001),
                "not-a-sha", "yesterday"), NOW))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.violations())
                        .extracting(v -> v.field())
                        .containsExactly("version", "description", "commitSha", "deployedAt"));
        assertThatThrownBy(() -> DeploymentService.validate(new DeploymentInput("1.0", null, null, null,
                "2026-12-01T12:30:00Z"), NOW))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.violations())
                        .extracting(v -> v.field()).containsExactly("deployedAt"));
        assertThatThrownBy(() -> DeploymentService.validate(new DeploymentInput("v".repeat(129), null, null, null,
                null), NOW)).isInstanceOf(ValidationFailedException.class);
    }

    @Test
    void anExplicitTimeInTheLastThirtyDaysIsKept() {
        Valid v = DeploymentService.validate(new DeploymentInput("1.0", null, null, null, "2026-11-30T08:00:00Z"), NOW);
        assertThat(v.deployedAt()).isEqualTo(Instant.parse("2026-11-30T08:00:00Z"));
    }
}
