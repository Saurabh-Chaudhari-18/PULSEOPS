package com.pulseops.otlp.mapping;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reduces SQL text to its shape so that parameters and literal values are never stored
 * (spec: "Do not collect SQL parameters or sensitive query contents by default").
 * The OpenTelemetry Java agent already sanitizes statements by default; this is a second,
 * independent layer for SDKs or agents configured otherwise.
 */
public final class SqlSanitizer {

    static final int MAX_LENGTH = 500;
    /**
     * Longer statements are cut before sanitizing (the stored shape is at most 500 characters).
     * Literals cut open by this are still hidden (see {@link #stripLiterals}).
     */
    static final int MAX_INPUT = 20_000;

    private static final Pattern NUMBER = Pattern.compile("(?<![A-Za-z_$0-9.])-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b");
    private static final Pattern HEX_LITERAL = Pattern.compile("\\b0[xX][0-9a-fA-F]+\\b");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private SqlSanitizer() {
    }

    public static String sanitize(String sql) {
        if (sql == null || sql.isBlank()) {
            return null;
        }
        String s = stripLiterals(sql.length() > MAX_INPUT ? sql.substring(0, MAX_INPUT) : sql);
        s = HEX_LITERAL.matcher(s).replaceAll("?");
        s = NUMBER.matcher(s).replaceAll("?");
        s = collapseInLists(s);
        s = WHITESPACE.matcher(s).replaceAll(" ").trim();
        return s.length() <= MAX_LENGTH ? s : s.substring(0, MAX_LENGTH);
    }

    /**
     * Replaces every {@code '...'} literal (with {@code ''} escapes) and {@code $$...$$} block by
     * {@code ?}. A literal or block left open (for example by truncation) is hidden up to the end.
     * A plain scan instead of a regex: Java's regex engine recurses per repetition and overflows
     * the stack on long literals.
     */
    static String stripLiterals(String sql) {
        StringBuilder out = new StringBuilder(Math.min(sql.length(), 1024));
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'') {
                i++;
                while (i < n) {
                    if (sql.charAt(i) == '\'') {
                        if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    i++;
                }
                out.append('?');
            } else if (c == '$' && i + 1 < n && sql.charAt(i + 1) == '$') {
                int close = sql.indexOf("$$", i + 2);
                i = close < 0 ? n : close + 2;
                out.append('?');
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** {@code (?, ?, ?)} becomes {@code (?)}, so IN lists of any length have one shape. */
    static String collapseInLists(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        int n = s.length();
        while (i < n) {
            if (s.charAt(i) == '(') {
                int j = skipSpaces(s, i + 1);
                int items = 0;
                while (j < n && s.charAt(j) == '?') {
                    items++;
                    j = skipSpaces(s, j + 1);
                    if (j < n && s.charAt(j) == ',') {
                        j = skipSpaces(s, j + 1);
                        continue;
                    }
                    break;
                }
                if (items >= 2 && j < n && s.charAt(j) == ')') {
                    out.append("(?)");
                    i = j + 1;
                    continue;
                }
            }
            out.append(s.charAt(i));
            i++;
        }
        return out.toString();
    }

    private static int skipSpaces(String s, int from) {
        int i = from;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    /** Maps an operation name or statement to the database_operations.operation_type CHECK values. */
    public static String operationType(String operationName, String statement) {
        String word = firstWord(operationName);
        String type = classify(word);
        if (!"OTHER".equals(type) || statement == null) {
            return type;
        }
        return classify(firstWord(statement));
    }

    private static String classify(String word) {
        if (word == null) {
            return "OTHER";
        }
        return switch (word) {
            case "SELECT", "WITH" -> "SELECT";
            case "INSERT", "UPSERT", "MERGE" -> "INSERT";
            case "UPDATE" -> "UPDATE";
            case "DELETE" -> "DELETE";
            case "CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME" -> "DDL";
            case "CALL", "EXEC", "EXECUTE" -> "CALL";
            default -> "OTHER";
        };
    }

    private static String firstWord(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.stripLeading();
        int end = 0;
        while (end < trimmed.length() && Character.isLetter(trimmed.charAt(end))) {
            end++;
        }
        return end == 0 ? null : trimmed.substring(0, end).toUpperCase(Locale.ROOT);
    }
}
