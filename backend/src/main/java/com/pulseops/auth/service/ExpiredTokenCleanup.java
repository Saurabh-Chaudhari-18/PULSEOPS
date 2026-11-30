package com.pulseops.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import com.pulseops.auth.repository.RefreshTokenRepository;
import com.pulseops.auth.repository.UserActionTokenRepository;
import com.pulseops.common.config.PulseOpsProperties;
import com.pulseops.common.jobs.JobLeases;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes refresh tokens and one-time tokens (email verification, password reset) that expired
 * more than a day ago. Expired tokens are already useless; this only stops the tables growing.
 * The day of grace keeps a just-expired, already-rotated refresh token around long enough that
 * presenting it is still recognised as reuse rather than as an unknown token.
 */
@Component
public class ExpiredTokenCleanup {

    static final Duration GRACE = Duration.ofDays(1);

    private static final Logger log = LoggerFactory.getLogger(ExpiredTokenCleanup.class);

    private final JobLeases leases;
    private final RefreshTokenRepository refreshTokens;
    private final UserActionTokenRepository actionTokens;
    private final PulseOpsProperties props;
    private final Clock clock;

    public ExpiredTokenCleanup(RefreshTokenRepository refreshTokens, UserActionTokenRepository actionTokens,
                               PulseOpsProperties props, Clock clock, JobLeases leases) {
        this.leases = leases;
        this.refreshTokens = refreshTokens;
        this.actionTokens = actionTokens;
        this.props = props;
        this.clock = clock;
    }

    /** Runs with the retention job's schedule and switch. */
    @Scheduled(initialDelayString = "${pulseops.retention.interval:1h}",
            fixedDelayString = "${pulseops.retention.interval:1h}")
    public void scheduled() {
        if (!props.retention().enabled()) {
            return;
        }
        try {
            leases.runExclusively("token-cleanup", props.retention().interval(), this::runOnce);
        } catch (RuntimeException e) {
            log.warn("Expired token cleanup failed: {}", e.toString());
        }
    }

    @Transactional
    public int runOnce() {
        Instant cutoff = clock.instant().minus(GRACE);
        int refresh = refreshTokens.deleteExpiredBefore(cutoff);
        int action = actionTokens.deleteExpiredBefore(cutoff);
        if (refresh + action > 0) {
            log.info("Deleted {} expired refresh tokens and {} expired one-time tokens", refresh, action);
        }
        return refresh + action;
    }
}
