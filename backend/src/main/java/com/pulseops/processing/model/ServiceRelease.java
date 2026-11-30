package com.pulseops.processing.model;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The version of a service that produced a batch of telemetry, as reported by OpenTelemetry
 * resource attributes. All parts are sanitised; {@code version} is never blank.
 */
public record ServiceRelease(String version, String environment, String commitSha) {

    public static final int MAX_VERSION = 128;
    public static final int MAX_ENVIRONMENT = 64;
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\p{Cf}]");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern COMMIT = Pattern.compile("^[0-9a-f]{7,64}$");

    /**
     * Reads {@code service.version}, {@code deployment.environment.name} (or the older
     * {@code deployment.environment}) and {@code vcs.ref.head.revision}.
     *
     * @return null when the resource carries no usable version
     */
    public static ServiceRelease fromResource(Map<String, Object> resource) {
        if (resource == null) {
            return null;
        }
        String version = clean(resource.get("service.version"), MAX_VERSION);
        if (version == null) {
            return null;
        }
        Object env = resource.get("deployment.environment.name");
        if (env == null) {
            env = resource.get("deployment.environment");
        }
        return new ServiceRelease(version, clean(env, MAX_ENVIRONMENT), commit(resource.get("vcs.ref.head.revision")));
    }

    /** Turns whitespace runs into one space, removes other control and format characters, trims, truncates; null if empty. */
    public static String clean(Object raw, int max) {
        if (raw == null) {
            return null;
        }
        String s = CONTROL.matcher(SPACES.matcher(String.valueOf(raw)).replaceAll(" ")).replaceAll("").trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > max ? s.substring(0, max).trim() : s;
    }

    /** A lower-case hex commit id of 7–64 characters, or null. */
    public static String commit(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return COMMIT.matcher(s).matches() ? s : null;
    }
}
