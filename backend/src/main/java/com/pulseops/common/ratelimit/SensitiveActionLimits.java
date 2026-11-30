package com.pulseops.common.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import com.pulseops.common.error.ApiException;

import org.springframework.stereotype.Component;

/**
 * Limits for signed-in actions that could be abused even by a legitimate account (security
 * audit, 2026-12-01). The general limit of 600 requests per minute is far too generous for them.
 * <ul>
 *   <li>Changing the password checks the current one: 5 tries per 15 minutes per user, so a
 *       stolen short-lived access token cannot be used to guess the password.</li>
 *   <li>Adding a member reveals whether an email has an account: 30 per hour per user.</li>
 *   <li>Test notifications send real email and webhook requests: 10 per hour per organization.</li>
 * </ul>
 * Per instance, like the other limits (KNOWN_ISSUES #51).
 */
@Component
public class SensitiveActionLimits {

    private final FixedWindowRateLimiter passwordChanges;
    private final FixedWindowRateLimiter memberAdditions;
    private final FixedWindowRateLimiter testNotifications;

    public SensitiveActionLimits() {
        this(Clock.systemUTC());
    }

    SensitiveActionLimits(Clock clock) {
        this.passwordChanges = new FixedWindowRateLimiter(5, Duration.ofMinutes(15), 100_000, clock);
        this.memberAdditions = new FixedWindowRateLimiter(30, Duration.ofHours(1), 100_000, clock);
        this.testNotifications = new FixedWindowRateLimiter(10, Duration.ofHours(1), 100_000, clock);
    }

    public void passwordChange(UUID userId) {
        require(passwordChanges.tryAcquire(userId.toString()));
    }

    public void memberAddition(UUID userId) {
        require(memberAdditions.tryAcquire(userId.toString()));
    }

    public void testNotification(UUID organizationId) {
        require(testNotifications.tryAcquire(organizationId.toString()));
    }

    private static void require(boolean allowed) {
        if (!allowed) {
            throw ApiException.tooManyRequests("Too many attempts. Please wait and try again.");
        }
    }
}
