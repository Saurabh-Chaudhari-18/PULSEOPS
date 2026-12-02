package com.pulseops.errors.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.pulseops.processing.model.LogRecordData;
import com.pulseops.processing.model.TelemetryEvent;
import com.pulseops.rca.service.LogFingerprints;

/**
 * Groups error log lines into issues (ADR-036), the way error trackers do: the same exception
 * thrown from the same place is one issue, however many times it happens and whatever ids or
 * numbers its message carries.
 *
 * <p>An exception is identified by its type and its top three <b>application</b> stack frames
 * (frames of the JDK, frameworks and libraries are skipped, line numbers ignored), so a fix that
 * moves code by a few lines keeps the issue, while the same exception from another place is a
 * different issue. Without a stack trace the type and the message's shape are used. An error log
 * line without an exception is grouped by its logger and the shape of its message.</p>
 *
 * <p>Pure and bounded: stack traces are read up to {@link #MAX_STACK} characters and every
 * pattern is linear, so crafted input cannot slow ingestion.</p>
 */
public final class ErrorGrouping {

    public static final int MAX_TITLE = 300;
    public static final int MAX_CULPRIT = 300;
    static final int MAX_STACK = 16_000;
    static final int FRAMES = 3;

    /** JVM/Node "at pkg.Class.method(File.java:12)" or "at fn (file.js:10:5)". */
    private static final Pattern AT_FRAME = Pattern.compile("^\\s*at\\s+([^\\s(]{1,300})");
    /** Python "File "app/orders.py", line 42, in place_order". */
    private static final Pattern PY_FRAME = Pattern.compile("^\\s*File \"([^\"]{1,300})\", line \\d+, in (\\S{1,200})");
    /** .NET "at Shop.Orders.Place() in /src/Orders.cs:line 12" is covered by AT_FRAME. */
    /** Trailing ":12" or ":12:5" of a frame that is a file location (Node anonymous frames). */
    private static final Pattern LINE_SUFFIX = Pattern.compile(":\\d{1,7}(?::\\d{1,7})?$");
    private static final Pattern TYPE_PREFIX = Pattern.compile(
            "^([A-Za-z_$][\\w$]{0,100}(?:\\.[A-Za-z_$][\\w$]{0,100}){0,30}(?:Exception|Error)):\\s");
    private static final List<String> LIBRARY_PREFIXES = List.of(
            "java.", "javax.", "jakarta.", "jdk.", "sun.", "com.sun.", "kotlin.", "kotlinx.", "scala.",
            "org.springframework.", "org.apache.", "org.hibernate.", "org.postgresql.", "org.h2.", "com.zaxxer.",
            "io.netty.", "reactor.", "io.opentelemetry.", "com.fasterxml.", "org.eclipse.", "io.undertow.",
            "org.junit.", "net.bytebuddy.", "feign.", "okhttp3.", "retrofit2.", "com.google.", "io.micrometer.",
            "system.", "microsoft.", "node:", "internal/", "<anonymous>");

    public record Grouping(String fingerprint, String kind, String exceptionType, String title, String culprit,
                           String message, String stackTrace) {
    }

    private ErrorGrouping() {
    }

    /** The issue an ERROR or FATAL log line belongs to; null for other levels. */
    public static Grouping of(LogRecordData log) {
        if (log == null || !("ERROR".equals(log.level()) || "FATAL".equals(log.level()))) {
            return null;
        }
        Map<String, Object> a = log.attributes();
        String type = text(a.get("exception.type"));
        String message = text(a.get("exception.message"));
        if (message == null) {
            message = log.message();
        }
        return group(type, message, text(a.get("exception.stacktrace")), log.logger());
    }

    /** The issue of a REST error event: its errorType (or name), message and stack trace. */
    public static Grouping of(TelemetryEvent event) {
        TelemetryEvent.Failure f = event.error();
        String type = f != null && f.type() != null && !f.type().isBlank() ? f.type() : event.name();
        String message = f != null && f.message() != null && !f.message().isBlank() ? f.message() : event.name();
        return group(type, message, f == null ? null : f.stackTrace(), null);
    }

    /**
     * Groups one error. {@code type} is the exception class (null for a plain error log line),
     * {@code logger} names where a plain line was written.
     */
    public static Grouping group(String type, String message, String stackTrace, String logger) {
        String stack = stackTrace == null ? null
                : stackTrace.length() > MAX_STACK ? stackTrace.substring(0, MAX_STACK) : stackTrace;
        String cleanType = type == null || type.isBlank() ? null : type.trim();
        String firstLine = firstLine(message);
        if (cleanType == null) {
            // Many loggers write "SomeException: message" as the line itself: recognise that shape.
            Matcher m = TYPE_PREFIX.matcher(firstLine);
            if (m.find() && stack != null) {
                cleanType = m.group(1);
            }
        }
        if (cleanType != null) {
            List<String> frames = appFrames(stack);
            String shape = frames.isEmpty() ? LogFingerprints.of(stripPrefix(firstLine, cleanType)) : String.join("|", frames);
            String culprit = frames.isEmpty() ? null : frames.get(0);
            String detail = stripPrefix(firstLine, cleanType);
            String title = simpleName(cleanType) + (detail.isEmpty() ? "" : ": " + detail);
            return new Grouping(hash("exception|" + cleanType + "|" + shape), "exception", truncate(cleanType, 300),
                    truncate(title, MAX_TITLE), truncate(culprit, MAX_CULPRIT), message, stack);
        }
        String where = logger == null || logger.isBlank() ? "" : logger.trim();
        String title = firstLine.isEmpty() ? "Error without a message" : firstLine;
        return new Grouping(hash("log|" + where + "|" + LogFingerprints.of(firstLine)), "log", null,
                truncate(title, MAX_TITLE), truncate(where.isEmpty() ? null : where, MAX_CULPRIT), message, stack);
    }

    /** Up to three application frames, innermost first, without line numbers. */
    static List<String> appFrames(String stack) {
        List<String> all = new ArrayList<>();
        List<String> python = new ArrayList<>();
        if (stack == null) {
            return all;
        }
        for (String line : stack.split("\n", 400)) {
            Matcher at = AT_FRAME.matcher(line);
            if (at.find()) {
                all.add(LINE_SUFFIX.matcher(at.group(1)).replaceFirst(""));
                continue;
            }
            Matcher py = PY_FRAME.matcher(line);
            if (py.find()) {
                python.add(py.group(1) + ":" + py.group(2));
            }
        }
        // Python prints the innermost frame last.
        for (int i = python.size() - 1; i >= 0; i--) {
            all.add(python.get(i));
        }
        List<String> app = new ArrayList<>();
        for (String f : all) {
            if (!isLibrary(f)) {
                app.add(f);
                if (app.size() == FRAMES) {
                    break;
                }
            }
        }
        // Only library frames: the top ones still tell places apart.
        if (app.isEmpty()) {
            return all.subList(0, Math.min(FRAMES, all.size()));
        }
        return app;
    }

    static boolean isLibrary(String frame) {
        String f = frame.toLowerCase(Locale.ROOT);
        if (f.contains("site-packages/") || f.contains("dist-packages/") || f.contains("node_modules/")
                || f.startsWith("/usr/lib/")) {
            return true;
        }
        for (String p : LIBRARY_PREFIXES) {
            if (f.startsWith(p)) {
                return true;
            }
        }
        return f.contains("$$") || f.contains(".reflect.") || f.contains("cglib");
    }

    /** "java.lang.IllegalStateException" → "IllegalStateException". */
    static String simpleName(String type) {
        int dot = type.lastIndexOf('.');
        return dot >= 0 && dot < type.length() - 1 ? type.substring(dot + 1) : type;
    }

    private static String stripPrefix(String line, String type) {
        String s = line.trim();
        for (String prefix : List.of(type + ": ", simpleName(type) + ": ")) {
            if (s.startsWith(prefix)) {
                return s.substring(prefix.length()).trim();
            }
        }
        return s.equals(type) || s.equals(simpleName(type)) ? "" : s;
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        String s = message.length() > 2_000 ? message.substring(0, 2_000) : message;
        return s.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value);
        return s.isBlank() ? null : s;
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    /** First 16 bytes of SHA-256, as 32 hex characters. */
    static String hash(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
