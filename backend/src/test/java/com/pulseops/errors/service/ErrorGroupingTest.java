package com.pulseops.errors.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.pulseops.errors.service.ErrorGrouping.Grouping;
import com.pulseops.integration.domain.IntegrationType;
import com.pulseops.processing.model.EventType;
import com.pulseops.processing.model.IngestBatch;
import com.pulseops.processing.model.LogRecordData;
import com.pulseops.processing.model.TelemetryEvent;

import org.junit.jupiter.api.Test;

class ErrorGroupingTest {

    private static final String JAVA_STACK = """
            java.lang.IllegalStateException: Card 4111 declined for order 9812
            \tat com.shop.payment.CardClient.charge(CardClient.java:88)
            \tat com.shop.payment.PaymentService.pay(PaymentService.java:41)
            \tat com.shop.orders.OrderService.place(OrderService.java:120)
            \tat org.springframework.web.servlet.FrameworkServlet.service(FrameworkServlet.java:897)
            \tat java.base/java.lang.Thread.run(Thread.java:1583)
            """;

    private static LogRecordData log(String level, String message, String logger, Map<String, Object> attributes) {
        return new LogRecordData(Instant.parse("2026-12-01T10:15:00Z"), level, message, logger, null, null, attributes);
    }

    @Test
    void onlyErrorAndFatalLinesAreIssues() {
        assertThat(ErrorGrouping.of(log("WARN", "slow", "x", Map.of()))).isNull();
        assertThat(ErrorGrouping.of(log("INFO", "ok", "x", Map.of()))).isNull();
        assertThat(ErrorGrouping.of(log("ERROR", "boom", "x", Map.of()))).isNotNull();
        assertThat(ErrorGrouping.of(log("FATAL", "boom", "x", Map.of()))).isNotNull();
    }

    @Test
    void exceptionsGroupByTypeAndApplicationFramesNotByMessageOrLineNumbers() {
        Grouping a = ErrorGrouping.group("java.lang.IllegalStateException", "Card 4111 declined for order 9812",
                JAVA_STACK, null);
        Grouping b = ErrorGrouping.group("java.lang.IllegalStateException", "Card 5500 declined for order 77",
                JAVA_STACK.replace("CardClient.java:88", "CardClient.java:91"), null);
        assertThat(a.fingerprint()).isEqualTo(b.fingerprint()).hasSize(32);
        assertThat(a.kind()).isEqualTo("exception");
        assertThat(a.title()).isEqualTo("IllegalStateException: Card 4111 declined for order 9812");
        assertThat(a.culprit()).isEqualTo("com.shop.payment.CardClient.charge");

        // The same exception thrown somewhere else is a different issue.
        Grouping elsewhere = ErrorGrouping.group("java.lang.IllegalStateException", "Card declined",
                JAVA_STACK.replace("PaymentService.pay", "RefundService.refund"), null);
        assertThat(elsewhere.fingerprint()).isNotEqualTo(a.fingerprint());
    }

    @Test
    void libraryFramesAreSkippedButStillUsedWhenThereIsNothingElse() {
        assertThat(ErrorGrouping.appFrames(JAVA_STACK)).containsExactly("com.shop.payment.CardClient.charge",
                "com.shop.payment.PaymentService.pay", "com.shop.orders.OrderService.place");
        String onlyLibrary = "java.lang.NullPointerException\n\tat java.util.Objects.requireNonNull(Objects.java:233)\n";
        assertThat(ErrorGrouping.appFrames(onlyLibrary)).containsExactly("java.util.Objects.requireNonNull");
        assertThat(ErrorGrouping.isLibrary("org.hibernate.engine.Foo.bar")).isTrue();
        assertThat(ErrorGrouping.isLibrary("com.shop.Order$$SpringCGLIB$$0.place")).isTrue();
    }

    @Test
    void pythonAndNodeStacksAreUnderstood() {
        String python = """
                Traceback (most recent call last):
                  File "/usr/lib/python3/site-packages/flask/app.py", line 1484, in full_dispatch_request
                  File "/srv/app/orders.py", line 42, in place_order
                  File "/srv/app/payments.py", line 17, in charge
                ValueError: amount must be positive
                """;
        assertThat(ErrorGrouping.appFrames(python)).containsExactly("/srv/app/payments.py:charge",
                "/srv/app/orders.py:place_order");
        String node = """
                TypeError: Cannot read properties of undefined (reading 'id')
                    at OrderController.place (/app/src/orders.js:44:19)
                    at /app/node_modules/express/lib/router/layer.js:95:5
                    at /app/src/server.js:12:7
                """;
        assertThat(ErrorGrouping.appFrames(node)).containsExactly("OrderController.place", "/app/src/server.js");
    }

    @Test
    void exceptionsRecordedOnSpansUseTheirAttributes() {
        Grouping g = ErrorGrouping.of(log("ERROR", "java.lang.IllegalStateException: Card declined",
                "java.lang.IllegalStateException",
                Map.of("exception.type", "java.lang.IllegalStateException", "exception.stacktrace", JAVA_STACK)));
        assertThat(g.exceptionType()).isEqualTo("java.lang.IllegalStateException");
        assertThat(g.title()).isEqualTo("IllegalStateException: Card declined");
        assertThat(g.stackTrace()).contains("CardClient");
    }

    @Test
    void plainErrorLinesGroupByLoggerAndMessageShape() {
        Grouping a = ErrorGrouping.of(log("ERROR", "Timeout talking to supplier after 3012 ms (order 18)",
                "com.shop.Inventory", Map.of()));
        Grouping b = ErrorGrouping.of(log("ERROR", "Timeout talking to supplier after 2900 ms (order 7)",
                "com.shop.Inventory", Map.of()));
        Grouping otherLogger = ErrorGrouping.of(log("ERROR", "Timeout talking to supplier after 2900 ms (order 7)",
                "com.shop.Billing", Map.of()));
        assertThat(a.kind()).isEqualTo("log");
        assertThat(a.fingerprint()).isEqualTo(b.fingerprint());
        assertThat(otherLogger.fingerprint()).isNotEqualTo(a.fingerprint());
        assertThat(a.title()).isEqualTo("Timeout talking to supplier after 3012 ms (order 18)");
        assertThat(a.culprit()).isEqualTo("com.shop.Inventory");
    }

    @Test
    void restErrorEventsUseTheirErrorTypeOrName() {
        TelemetryEvent typed = new TelemetryEvent(EventType.ERROR, "PaymentDeclined", Instant.now(), Map.of(), null,
                null, new TelemetryEvent.Failure("PaymentException", "Card issuer declined", null), null, null);
        TelemetryEvent named = new TelemetryEvent(EventType.ERROR, "PaymentDeclined", Instant.now(), Map.of(), null,
                null, new TelemetryEvent.Failure(null, null, null), null, null);
        assertThat(ErrorGrouping.of(typed).title()).isEqualTo("PaymentException: Card issuer declined");
        assertThat(ErrorGrouping.of(named).title()).isEqualTo("PaymentDeclined");
        assertThat(ErrorGrouping.of(named).kind()).isEqualTo("exception");
    }

    @Test
    void hugeOrHostileInputIsBounded() {
        String huge = "x".repeat(200_000);
        Grouping g = ErrorGrouping.group(null, huge, huge, "logger");
        assertThat(g.title().length()).isLessThanOrEqualTo(ErrorGrouping.MAX_TITLE);
        assertThat(g.stackTrace().length()).isLessThanOrEqualTo(16_000);
        String deep = "a.".repeat(50_000) + "Exception: boom";
        assertThat(ErrorGrouping.group(null, deep, "at x.y()", null)).isNotNull();
    }

    @Test
    void aBatchIsGroupedPerIssueWithHourlyCountsAndTheNewestSample() {
        UUID org = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-12-01T10:59:00Z");
        Instant t2 = Instant.parse("2026-12-01T11:01:00Z");
        LogRecordData first = new LogRecordData(t1, "ERROR", "Timeout after 10 ms", "svc", "a".repeat(32), null, Map.of());
        LogRecordData second = new LogRecordData(t2, "ERROR", "Timeout after 99 ms", "svc", "b".repeat(32), null, Map.of());
        LogRecordData info = new LogRecordData(t2, "INFO", "fine", "svc", null, null, Map.of());
        IngestBatch batch = new IngestBatch(UUID.randomUUID(), org, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), IntegrationType.OTLP, t2, List.of(), List.of(), List.of(),
                List.of(second, first, info), List.of(), List.of());

        var grouped = ErrorIssueService.group(batch, List.of());

        assertThat(grouped).hasSize(1);
        var issue = grouped.values().iterator().next();
        assertThat(issue.count()).isEqualTo(2);
        assertThat(issue.first()).isEqualTo(t1);
        assertThat(issue.last()).isEqualTo(t2);
        assertThat(issue.traceId()).isEqualTo("b".repeat(32));
        assertThat(issue.grouping().title()).isEqualTo("Timeout after 99 ms");
        assertThat(issue.perHour()).containsEntry(Instant.parse("2026-12-01T10:00:00Z"), 1L)
                .containsEntry(Instant.parse("2026-12-01T11:00:00Z"), 1L);
    }

    @Test
    void statusFiltersAreValidated() {
        assertThat(ErrorIssueService.statuses(null)).isEqualTo("unresolved");
        assertThat(ErrorIssueService.statuses("all")).isEqualTo("unresolved,resolved,ignored");
        assertThat(ErrorIssueService.statuses("Resolved")).isEqualTo("resolved");
    }
}
