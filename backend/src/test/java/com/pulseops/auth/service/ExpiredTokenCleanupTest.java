package com.pulseops.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.pulseops.auth.repository.RefreshTokenRepository;
import com.pulseops.auth.repository.UserActionTokenRepository;
import com.pulseops.common.jobs.JobLeases;
import com.pulseops.testsupport.MutableClock;
import com.pulseops.testsupport.TestProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ExpiredTokenCleanupTest {

    @Mock RefreshTokenRepository refreshTokens;
    @Mock UserActionTokenRepository actionTokens;

    private final MutableClock clock = MutableClock.startingAt("2026-03-10T12:00:00Z");

    @Test
    void deletesOnlyTokensExpiredMoreThanADayAgo() {
        Instant cutoff = Instant.parse("2026-03-09T12:00:00Z");
        when(refreshTokens.deleteExpiredBefore(cutoff)).thenReturn(3);
        when(actionTokens.deleteExpiredBefore(cutoff)).thenReturn(2);

        int deleted = new ExpiredTokenCleanup(refreshTokens, actionTokens, TestProperties.defaults(), clock,
                mock(JobLeases.class)).runOnce();

        assertThat(deleted).isEqualTo(5);
        verify(refreshTokens).deleteExpiredBefore(cutoff);
        verify(actionTokens).deleteExpiredBefore(cutoff);
    }
}
