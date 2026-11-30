package com.pulseops.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.pulseops.common.error.ApiException;
import com.pulseops.testsupport.MutableClock;
import org.junit.jupiter.api.Test;

class SensitiveActionLimitsTest {

    private final MutableClock clock = MutableClock.startingAt("2026-12-01T10:00:00Z");
    private final SensitiveActionLimits limits = new SensitiveActionLimits(clock);

    @Test
    void passwordChangesAreLimitedToFiveInFifteenMinutesPerUser() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            limits.passwordChange(user);
        }
        assertThatThrownBy(() -> limits.passwordChange(user)).isInstanceOf(ApiException.class);
        limits.passwordChange(UUID.randomUUID());               // other users are unaffected
        clock.advance(java.time.Duration.ofMinutes(15));
        limits.passwordChange(user);                            // a new window
    }

    @Test
    void testNotificationsAreLimitedPerOrganization() {
        UUID org = UUID.randomUUID();
        for (int i = 0; i < 10; i++) {
            limits.testNotification(org);
        }
        assertThatThrownBy(() -> limits.testNotification(org))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(429));
    }

    @Test
    void memberAdditionsAreLimitedPerUser() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 30; i++) {
            limits.memberAddition(user);
        }
        assertThatThrownBy(() -> limits.memberAddition(user)).isInstanceOf(ApiException.class);
    }
}
