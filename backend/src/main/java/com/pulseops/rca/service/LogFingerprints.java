package com.pulseops.rca.service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reduces a log message to its shape so that "Order 4711 failed after 32 ms" and
 * "Order 4712 failed after 40 ms" count as the same problem.
 */
public final class LogFingerprints {

    private static final Pattern UUID_LIKE = Pattern.compile(
            "\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b");
    private static final Pattern HEX = Pattern.compile("\\b(0x)?[0-9a-fA-F]{12,}\\b");
    private static final Pattern QUOTED = Pattern.compile("'[^']*'|\"[^\"]*\"");
    private static final Pattern NUMBER = Pattern.compile("\\b\\d+([.,:]\\d+)*\\b");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    static final int MAX_LENGTH = 160;

    private LogFingerprints() {
    }

    public static String of(String message) {
        if (message == null) {
            return "";
        }
        String first = message.lines().findFirst().orElse("");
        String s = UUID_LIKE.matcher(first).replaceAll("<id>");
        s = HEX.matcher(s).replaceAll("<id>");
        s = QUOTED.matcher(s).replaceAll("<value>");
        s = NUMBER.matcher(s).replaceAll("<n>");
        s = SPACES.matcher(s).replaceAll(" ").trim();
        if (s.length() > MAX_LENGTH) {
            s = s.substring(0, MAX_LENGTH);
        }
        return s.toLowerCase(Locale.ROOT);
    }
}
