package com.pulseops.slo.service;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.pulseops.common.error.ApiException;
import com.pulseops.processing.service.LatencyHistogram;

/**
 * The arithmetic of service level objectives (ADR-035), kept pure so every rule is unit-tested.
 *
 * <p>An SLO allows a share of bad requests: its <b>error budget</b>, {@code 1 - target}. Over the
 * window, the budget left is {@code 1 - bad / (budget × valid)}; it goes below zero once the
 * objective is missed. The <b>burn rate</b> over a shorter period is how many times faster than
 * "exactly on budget" bad requests arrive: {@code (bad / valid) / budget}. A burn rate of 1 spends
 * the whole budget in exactly one window; 14.4 spends 2% of a 30-day budget in one hour.</p>
 */
public final class SloMath {

    /** Latency thresholds are histogram bounds, so "faster than the threshold" is an exact count. */
    public static final List<Double> LATENCY_THRESHOLDS = java.util.Arrays.stream(LatencyHistogram.BOUNDS_MS).boxed().toList();
    public static final List<Integer> WINDOWS = List.of(7, 14, 28, 30);
    public static final double MIN_TARGET = 50;
    public static final double MAX_TARGET = 99.999;
    /** Burn rates that spend 2% (fast) and 5% (slow) of a 30-day budget in their window (SRE workbook). */
    public static final double FAST_BURN = 14.4;
    public static final double SLOW_BURN = 6;
    /** Below this share of budget left an SLO is "at risk". */
    /** Absorbs floating-point error before rounding down a count. */
    static final double ROUNDING = 1e-6;

    public static final double AT_RISK_BUDGET = 0.25;

    public enum Status {
        HEALTHY, AT_RISK, BREACHED, NO_DATA;

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Requests judged in a period and how many of them were bad. */
    public record Counts(long valid, long bad) {
        public static final Counts NONE = new Counts(0, 0);

        public Counts {
            valid = Math.max(0, valid);
            bad = Math.max(0, Math.min(bad, valid));
        }

        public Counts plus(Counts o) {
            return new Counts(valid + o.valid, bad + o.bad);
        }
    }

    private SloMath() {
    }

    /** The share of good requests, 0–1; null without requests. */
    public static Double sli(Counts c) {
        return c.valid() == 0 ? null : 1.0 - (double) c.bad() / c.valid();
    }

    /** The allowed share of bad requests for a target in percent, e.g. 99.9 → 0.001. */
    public static double budget(double targetPercent) {
        return 1.0 - targetPercent / 100.0;
    }

    /** Share of the error budget left (1 = untouched, 0 = spent, negative = overspent); null without requests. */
    public static Double budgetRemaining(Counts c, double targetPercent) {
        if (c.valid() == 0) {
            return null;
        }
        return 1.0 - c.bad() / (budget(targetPercent) * c.valid());
    }

    /** How many times faster than "exactly on budget" bad requests arrive; null without requests. */
    public static Double burnRate(Counts c, double targetPercent) {
        if (c.valid() == 0) {
            return null;
        }
        return ((double) c.bad() / c.valid()) / budget(targetPercent);
    }

    /** Bad requests the whole window may still contain before the objective is missed (never negative). */
    public static long badRequestsLeft(Counts c, double targetPercent) {
        double allowed = budget(targetPercent) * c.valid();
        // 1 - 0.999 is a hair under 0.001 in floating point: without the nudge, 1,000,000 requests at
        // 99.9% would allow 999 bad requests instead of 1,000.
        return Math.max(0, (long) Math.floor(allowed - c.bad() + ROUNDING));
    }

    /**
     * How long the budget left lasts if bad requests keep arriving at {@code burnRate}: a burn rate
     * of 1 spends a whole budget in one window. Null when nothing is burning or nothing is left.
     */
    public static Duration timeToExhaustion(Double remaining, Double burnRate, int windowDays) {
        if (remaining == null || burnRate == null || remaining <= 0 || burnRate <= 0) {
            return null;
        }
        double hours = remaining * windowDays * 24.0 / burnRate;
        return Duration.ofMinutes(Math.max(1, Math.round(hours * 60)));
    }

    public static Status status(Counts window, double targetPercent, Double burn1h, Double burn6h) {
        Double remaining = budgetRemaining(window, targetPercent);
        if (remaining == null) {
            return Status.NO_DATA;
        }
        if (remaining <= 0) {
            return Status.BREACHED;
        }
        boolean fast = burn1h != null && burn1h >= FAST_BURN;
        boolean slow = burn6h != null && burn6h >= SLOW_BURN;
        return remaining < AT_RISK_BUDGET || fast || slow ? Status.AT_RISK : Status.HEALTHY;
    }

    /** The 1-based number of histogram buckets that count as "fast enough" for a threshold. */
    public static int fastBuckets(double thresholdMs) {
        int i = LATENCY_THRESHOLDS.indexOf(thresholdMs);
        if (i < 0) {
            throw ApiException.badRequest("INVALID_THRESHOLD", "latencyThresholdMs must be one of " + thresholds());
        }
        return i + 1;
    }

    public static void validateTarget(Double targetPercent) {
        if (targetPercent == null || targetPercent.isNaN() || targetPercent < MIN_TARGET || targetPercent > MAX_TARGET) {
            throw ApiException.badRequest("INVALID_TARGET", "targetPercent must be between 50 and 99.999");
        }
        // numeric(6,3): at most three decimals.
        if (Math.abs(targetPercent * 1000 - Math.rint(targetPercent * 1000)) > 1e-6) {
            throw ApiException.badRequest("INVALID_TARGET", "targetPercent takes at most three decimals");
        }
    }

    public static void validateWindow(Integer windowDays) {
        if (windowDays == null || !WINDOWS.contains(windowDays)) {
            throw ApiException.badRequest("INVALID_WINDOW", "windowDays must be 7, 14, 28 or 30");
        }
    }

    /** "99.9% of requests succeed" / "95% of requests finish within 500 ms". */
    public static String describe(String objective, double targetPercent, Double thresholdMs) {
        String target = percent(targetPercent);
        return "latency".equals(objective)
                ? target + " of requests finish within " + ms(thresholdMs)
                : target + " of requests succeed (no 5xx)";
    }

    public static String percent(double value) {
        String s = String.format(Locale.ROOT, "%.3f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
        return s + "%";
    }

    static String ms(Double v) {
        if (v == null) {
            return "";
        }
        return v >= 1000 && v % 1000 == 0 ? (long) (v / 1000) + " s"
                : v >= 1000 ? String.format(Locale.ROOT, "%.1f s", v / 1000) : Math.round(v) + " ms";
    }

    private static String thresholds() {
        return String.join(", ", LATENCY_THRESHOLDS.stream().map(d -> String.valueOf(d.longValue())).toList());
    }
}
