# Logs

Log lines from every service, newest first, searchable by text, level, service and trace. Messages were redacted when they arrived.

## Where logs come from

| Source | How |
|---|---|
| OpenTelemetry logs | The Java agent forwards Logback and Log4j output automatically; other SDKs export logs through their log bridge |
| Exceptions in traces | Every `exception` event on a span becomes an **ERROR** log line linked to that trace |
| REST `error` events | Stored as an ERROR log line with the message, error type and stack trace |

Log levels are normalised to **TRACE, DEBUG, INFO, WARN, ERROR, FATAL**, from the OpenTelemetry severity number or, if missing, its text.

## The screen

**Observe → Logs** has, from top to bottom:

1. **Filters**: time range, service (or all services), **minimum level** (*All levels*, or WARN to show WARN, ERROR and FATAL, and so on), and **Search messages**.
2. **Log volume**: a chart of lines per minute (or per hour for long ranges), split by level. A sudden band of ERROR is easy to spot here before reading any line.
3. **Log lines**: time, service, level and message. Select a line to expand it and see its **logger**, **trace ID** (a link to the trace) and **attributes**.

**Load more** at the bottom fetches older lines.

## Searching

- Text search is **case-insensitive** and matches anywhere in the message (`timeout` finds *Statement timeout after 3000 ms*). Up to 200 characters.
- Combine search with a service and a minimum level: *payment-service, ERROR, "timeout"*.
- To see every line of one request, open its trace: the trace page lists the logs written during it. A Logs address can also carry a trace filter (`?trace=<trace ID>`); the page then shows *Showing trace 4bf92f3577b3…* with **show all** to remove it.

All filters are stored in the page address, so a search can be shared as a link.

## Logs and traces together

When a service's logging is instrumented by OpenTelemetry, every log line written while handling a request carries that request's trace and span IDs. That is what makes these links work:

- From a **log line** → the **trace**: what else happened in that request, which service was slow, which call failed.
- From a **trace** → its **logs**: the trace page lists the log lines written during it.
- From an **incident** → *Warnings and errors* evidence: the WARN and ERROR lines of the affected services during the incident.

## Privacy

Log messages pass through the same redaction as everything else on arrival: bearer tokens, JWTs, PulseOps keys, passwords in URLs, `password=…`-style pairs, secret-named JSON fields and card numbers are replaced with `[REDACTED]` before storage. Attributes with secret-looking names (password, token, authorization, cookie, API key, card number, CVV, …) are redacted too. See [Privacy and redaction](../send-data/privacy.md).

Redaction is a safety net, not a licence: do not log secrets or personal data on purpose.

## Limits

- Messages are kept up to 8,000 characters; stack traces up to 16,000.
- Logs are kept for 7 days by default ([Data retention](../admin/data-retention.md)).
- Text search scans the chosen time range. It is fast for small and medium volumes; for very large log volumes, narrow the range or the service first.

## Related

- [Traces](traces.md)
- [API reference: logs](../reference/api-telemetry.md#logs)
