#!/usr/bin/env python3
"""
PulseOps demo data: three applications, seven services that call each other, two hours of
normal history, then a live run with three problems (two incidents). DEVELOPMENT ONLY.

It signs in as the demo account (creating it, the organization, applications, services, an
email alert channel and two alert rules if they are missing), issues one integration key per
application (valid 7 days), loads the history (on a later run: only the gap since the last
data, so no minute is counted twice), then keeps sending live telemetry:

  minute  3  a new payment-service release (2.5.0 on the first run) is deployed; a new query is
             slow, the connection pool fills, payments time out and checkout fails   (fixed at 15)
  minute  8  the external supplier API starts failing; inventory-service slows down and errors
  minute 14  mobile-bff traffic falls by 90% (a broken app release)
  minute 22  everything is healthy again; incidents recover

Uses only the Python standard library (3.8+). Telemetry goes in through the real OpenTelemetry
(OTLP/HTTP protobuf) endpoint, exactly as an instrumented application would send it.

  python scripts/demo_data.py                      # history + 30 live minutes
  python scripts/demo_data.py --url http://localhost:18080
  python scripts/demo_data.py --live-minutes 0     # history only
  python scripts/demo_data.py --past-incidents     # the incidents as past data, at once: for Replay
"""

import argparse
import gzip
import json
import os
import random
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone

DEMO_EMAIL = "demo@example.com"
DEMO_PASSWORD = "pulseops-local-demo-only"
ORG_NAME = "PulseOps Demo"

# --------------------------------------------------------------------------------------------
# Just enough protobuf for OTLP (field numbers from opentelemetry-proto).
# --------------------------------------------------------------------------------------------


def _varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def _key(field, wire):
    return _varint((field << 3) | wire)


def f_varint(field, n):
    return _key(field, 0) + _varint(n)


def f_bytes(field, b):
    return _key(field, 2) + _varint(len(b)) + b


def f_str(field, s):
    return f_bytes(field, s.encode("utf-8"))


def f_fixed64(field, n):
    return _key(field, 1) + struct.pack("<Q", n)


def f_double(field, x):
    return _key(field, 1) + struct.pack("<d", x)


def any_value(v):
    if isinstance(v, bool):
        return f_varint(2, 1 if v else 0)
    if isinstance(v, int):
        return f_varint(3, v)
    if isinstance(v, float):
        return f_double(4, v)
    return f_str(1, str(v))


def key_values(field, attrs):
    return b"".join(f_bytes(field, f_str(1, k) + f_bytes(2, any_value(v)))
                    for k, v in attrs.items() if v is not None)


SCOPE = f_str(1, "pulseops-demo-data") + f_str(2, "1.0")

SPAN_INTERNAL, SPAN_SERVER, SPAN_CLIENT, SPAN_PRODUCER, SPAN_CONSUMER = 1, 2, 3, 4, 5
STATUS_ERROR = 2


def ns(t):
    return int(t.timestamp() * 1_000_000_000)


def encode_span(s):
    b = f_bytes(1, s["trace"]) + f_bytes(2, s["id"])
    if s.get("parent"):
        b += f_bytes(4, s["parent"])
    b += f_str(5, s["name"]) + f_varint(6, s["kind"])
    b += f_fixed64(7, ns(s["start"])) + f_fixed64(8, ns(s["end"]))
    b += key_values(9, s["attrs"])
    for ev in s.get("events", []):
        b += f_bytes(11, f_fixed64(1, ns(ev["time"])) + f_str(2, ev["name"]) + key_values(3, ev["attrs"]))
    if s.get("error"):
        b += f_bytes(15, f_str(2, s["error"][:200]) + f_varint(3, STATUS_ERROR))
    return b


def encode_log(r):
    b = f_fixed64(1, ns(r["time"])) + f_varint(2, r["severity"]) + f_str(3, r["level"])
    b += f_bytes(5, any_value(r["body"])) + key_values(6, r.get("attrs", {}))
    if r.get("trace"):
        b += f_bytes(9, r["trace"]) + f_bytes(10, r["span"])
    return b


def encode_gauge(name, unit, points):
    dps = b"".join(f_bytes(1, key_values(7, attrs) + f_fixed64(3, ns(t)) + f_double(4, float(v)))
                   for t, v, attrs in points)
    return f_str(1, name) + f_str(3, unit) + f_bytes(5, dps)


def export_request(per_service, encode, resources):
    """One Export*ServiceRequest: a resource block per service (field 1), items in one scope."""
    out = b""
    for service, items in per_service.items():
        if not items:
            continue
        scope = f_bytes(1, SCOPE) + b"".join(f_bytes(2, encode(i)) for i in items)
        out += f_bytes(1, f_bytes(1, key_values(1, resources[service])) + f_bytes(2, scope))
    return out


def partial_success(body):
    """Reads partial_success (field 1: rejected count = 1, error_message = 2) from a response."""
    try:
        i = 0
        while i < len(body):
            tag = body[i]
            i += 1
            if tag != 0x0A:
                return None
            length, shift = 0, 0
            while True:
                byte = body[i]
                i += 1
                length |= (byte & 0x7F) << shift
                shift += 7
                if not byte & 0x80:
                    break
            inner, i = body[i:i + length], i + length
            rejected, message, j = 0, "", 0
            while j < len(inner):
                t = inner[j]
                j += 1
                if t == 0x08:
                    rejected, shift = 0, 0
                    while True:
                        byte = inner[j]
                        j += 1
                        rejected |= (byte & 0x7F) << shift
                        shift += 7
                        if not byte & 0x80:
                            break
                elif t == 0x12:
                    n = inner[j]
                    message = inner[j + 1:j + 1 + n].decode("utf-8", "replace")
                    j += 1 + n
                else:
                    break
            return rejected, message
    except IndexError:
        return None
    return None


# --------------------------------------------------------------------------------------------
# The world being simulated.
# --------------------------------------------------------------------------------------------

APPS = [
    {"name": "Shop", "environment": "PRODUCTION", "region": "ap-south-1", "applicationType": "Web application",
     "techStack": "Java 21 / Spring Boot, Node.js, Python",
     "description": "Online store: storefront gateway, orders, payments and stock.",
     "services": [
         ("web-gateway", "NODEJS", "Storefront API gateway", "nodejs", "3.2.1"),
         ("order-service", "JAVA_SPRING_BOOT", "Orders and checkout", "java", "1.8.0"),
         ("payment-service", "JAVA_SPRING_BOOT", "Card payments through Stripe", "java", "2.4.0"),
         ("inventory-service", "PYTHON", "Stock levels and supplier availability", "python", "0.9.4"),
     ]},
    {"name": "Mobile API", "environment": "PRODUCTION", "region": "ap-south-1", "applicationType": "Mobile backend",
     "techStack": "Node.js, Go",
     "description": "Backend for the iOS and Android apps.",
     "services": [
         ("mobile-bff", "NODEJS", "Backend-for-frontend of the mobile apps", "nodejs", "5.1.0"),
         ("user-service", "GO", "Accounts and sessions", "go", "1.12.3"),
     ]},
    {"name": "Analytics", "environment": "STAGING", "region": "eu-west-1", "applicationType": "Data pipeline",
     "techStack": "Python",
     "description": "Turns order events into reporting tables.",
     "services": [
         ("report-worker", "PYTHON", "Consumes order events, builds daily reports", "python", "0.3.0"),
     ]},
]

JVM_SERVICES = {"order-service", "payment-service"}
SERVICE_APP = {s[0]: app["name"] for app in APPS for s in app["services"]}
SERVICE_ENV = {s[0]: app["environment"].lower() for app in APPS for s in app["services"]}

# Live-run timeline in minutes after the history ends.
DEPLOY_BAD, DEPLOY_FIX = 3, 15
SUPPLIER_DOWN = (8, 20)
MOBILE_DROP = (14, 22)


class World:
    """Generates spans, logs and metrics for a slice of time. All randomness from one seed."""

    def __init__(self, live_start, seed=7, payment_versions=("2.4.0", "2.5.0", "2.5.1"), first_run=True):
        self.rng = random.Random(seed)
        self.live_start = live_start
        self.payment_versions = payment_versions
        self.first_run = first_run
        self.versions = {s[0]: s[4] for app in APPS for s in app["services"]}
        self.counter = 48000

    # -- timeline -------------------------------------------------------------------------
    def minute_of(self, t):
        return (t - self.live_start).total_seconds() / 60.0

    def payment_broken(self, t):
        return DEPLOY_BAD <= self.minute_of(t) < DEPLOY_FIX

    def supplier_down(self, t):
        return SUPPLIER_DOWN[0] <= self.minute_of(t) < SUPPLIER_DOWN[1]

    def mobile_drop(self, t):
        return MOBILE_DROP[0] <= self.minute_of(t) < MOBILE_DROP[1]

    def version(self, service, t):
        m = self.minute_of(t)
        if service == "payment-service":
            before, bad, fixed = self.payment_versions
            return before if m < DEPLOY_BAD else bad if m < DEPLOY_FIX else fixed
        if service == "order-service" and m < -60 and self.first_run:
            return "1.7.9"
        return self.versions[service]

    def resource(self, service, t):
        return {
            "service.name": service,
            "service.version": self.version(service, t),
            "deployment.environment.name": SERVICE_ENV[service],
            "telemetry.sdk.language": next(s[3] for a in APPS for s in a["services"] if s[0] == service),
            "host.name": service + "-" + ("7f9c" if service in JVM_SERVICES else "a41d"),
        }

    # -- helpers --------------------------------------------------------------------------
    def ids(self, n):
        return bytes(self.rng.getrandbits(8) for _ in range(n))

    def dur(self, median_ms, spread=0.35):
        return max(0.4, self.rng.lognormvariate(0, spread) * median_ms)

    def next_id(self):
        self.counter += 1
        return self.counter

    def count(self, per_minute, seconds):
        expected = per_minute * seconds / 60.0
        whole = int(expected)
        return whole + (1 if self.rng.random() < expected - whole else 0)

    # -- span builders --------------------------------------------------------------------
    def span(self, out, service, trace, parent, name, kind, start, ms, attrs, error=None, events=None, sid=None):
        s = {"service": service, "trace": trace, "id": sid or self.ids(8), "parent": parent, "name": name, "kind": kind,
             "start": start, "end": start + timedelta(milliseconds=ms), "attrs": attrs, "error": error,
             "events": events or []}
        out["spans"].append(s)
        return s

    def exception(self, at, etype, message, frames):
        stack = etype + ": " + message + "\n" + "\n".join("\tat " + f for f in frames)
        return [{"time": at, "name": "exception",
                 "attrs": {"exception.type": etype, "exception.message": message, "exception.stacktrace": stack}}]

    def log(self, out, service, at, level, body, span=None, attrs=None):
        severity = {"DEBUG": 5, "INFO": 9, "WARN": 13, "ERROR": 17}[level]
        out["logs"].append({"service": service, "time": at, "severity": severity, "level": level, "body": body,
                            "trace": span["trace"] if span else None, "span": span["id"] if span else None,
                            "attrs": attrs or {}})

    def server(self, out, service, trace, parent, method, route, path, start, ms, status, error=None, events=None,
               sid=None):
        return self.span(out, service, trace, parent, method + " " + route, SPAN_SERVER, start, ms,
                         {"http.request.method": method, "http.route": route, "url.path": path,
                          "http.response.status_code": status, "server.address": service},
                         error=error, events=events, sid=sid)

    def http_client(self, out, service, trace, parent, method, url, start, ms, status, peer=None, error=None,
                    sid=None):
        host = urllib.parse.urlparse(url).hostname
        if error is None and status >= 500:
            error = "HTTP %d" % status
        return self.span(out, service, trace, parent, method, SPAN_CLIENT, start, ms,
                         {"http.request.method": method, "url.full": url, "server.address": host,
                          "http.response.status_code": status, "peer.service": peer}, error=error, sid=sid)

    def db(self, out, service, trace, parent, database, op, table, sql, start, ms, error=None, events=None):
        return self.span(out, service, trace, parent, op + " " + database + "." + table, SPAN_CLIENT, start, ms,
                         {"db.system.name": "postgresql", "db.namespace": database, "db.operation.name": op,
                          "db.collection.name": table, "db.query.text": sql, "server.address": "db-" + database},
                         error=error, events=events)

    # -- request flows --------------------------------------------------------------------
    def payment(self, out, trace, parent, at, order_id):
        """payment-service POST /payments: the incident's origin."""
        broken = self.payment_broken(at)
        cursor = at + timedelta(milliseconds=self.dur(2))
        children_ms = 0.0
        sql = ("SELECT id, status, amount FROM payments WHERE order_id = %d AND status = 'pending' "
               "ORDER BY created_at DESC LIMIT 1" % order_id)
        root_id = self.ids(8)
        if broken:
            ms = min(3000.0, self.dur(820, 0.45))
            timeout = self.rng.random() < 0.22
        else:
            ms, timeout = self.dur(14), False
        db_events, db_error = None, None
        if timeout:
            ms = 3000.0
            db_error = "ERROR: canceling statement due to statement timeout"
            db_events = self.exception(cursor + timedelta(milliseconds=ms), "org.postgresql.util.PSQLException",
                                       db_error, ["org.postgresql.core.v3.QueryExecutorImpl.receiveErrorResponse",
                                                  "com.zaxxer.hikari.pool.ProxyPreparedStatement.executeQuery",
                                                  "com.shop.payment.PaymentRepository.findPending(PaymentRepository.java:88)"])
        self.db(out, "payment-service", trace, root_id, "shop", "SELECT", "payments", sql, cursor, ms,
                error=db_error, events=db_events)
        cursor += timedelta(milliseconds=ms + 1)
        children_ms += ms + 1
        status, error, events = 201, None, None
        if timeout:
            status = 500
            error = "Payment lookup timed out"
            events = self.exception(cursor, "org.springframework.dao.QueryTimeoutException",
                                    "PreparedStatementCallback; SQL [SELECT ... FROM payments ...]; statement timeout",
                                    ["com.shop.payment.PaymentService.authorise(PaymentService.java:142)",
                                     "com.shop.payment.PaymentController.create(PaymentController.java:57)"])
        else:
            stripe_ms = self.dur(180, 0.3)
            declined = self.rng.random() < 0.03
            self.http_client(out, "payment-service", trace, root_id, "POST", "https://api.stripe.com/v1/charges",
                             cursor, stripe_ms, 402 if declined else 200, peer="stripe-api")
            cursor += timedelta(milliseconds=stripe_ms)
            children_ms += stripe_ms
            insert = ("INSERT INTO payments (order_id, amount, status, card_last4) VALUES (%d, %.2f, 'authorised', '4242')"
                      % (order_id, self.rng.uniform(5, 400)))
            ims = self.dur(4)
            self.db(out, "payment-service", trace, root_id, "shop", "INSERT", "payments", insert, cursor, ims)
            children_ms += ims
            if declined:
                status = 402
        total = children_ms + self.dur(6)
        s = {"service": "payment-service", "trace": trace, "id": root_id, "parent": parent, "name": "POST /payments",
             "kind": SPAN_SERVER, "start": at, "end": at + timedelta(milliseconds=total),
             "attrs": {"http.request.method": "POST", "http.route": "/payments", "url.path": "/payments",
                       "http.response.status_code": status, "server.address": "payment-service"},
             "error": error, "events": events or []}
        out["spans"].append(s)
        if timeout:
            self.log(out, "payment-service", s["end"], "ERROR",
                     "Payment authorisation failed for order ord-%d: statement timeout after 3000 ms" % order_id, s)
            if self.rng.random() < 0.5:
                self.log(out, "payment-service", at, "WARN",
                         "HikariPool-1 - Connection is not available, request timed out after 3000ms.", s)
        elif status == 402:
            self.log(out, "payment-service", s["end"], "WARN", "Card declined for order ord-%d (insufficient funds)" % order_id, s)
        return total, status

    def checkout(self, out, at):
        trace = self.ids(16)
        order_id = self.next_id()
        gw_id, order_root = self.ids(8), self.ids(8)
        cursor = at + timedelta(milliseconds=self.dur(3))
        # gateway -> order-service
        call_start = cursor
        o_cursor = call_start + timedelta(milliseconds=1.5)
        o_children = 0.0
        ins_ms = self.dur(6)
        self.db(out, "order-service", trace, order_root, "shop", "INSERT", "orders",
                "INSERT INTO orders (customer_id, total, status) VALUES (%d, %.2f, 'new')" % (self.rng.randint(1000, 9999),
                                                                                          self.rng.uniform(5, 400)),
                o_cursor, ins_ms)
        o_cursor += timedelta(milliseconds=ins_ms)
        o_children += ins_ms
        pay_client_id = self.ids(8)
        pay_start = o_cursor + timedelta(milliseconds=1)
        pay_ms, pay_status = self.payment(out, trace, pay_client_id, pay_start + timedelta(milliseconds=1), order_id)
        pay_total = pay_ms + 2
        out["spans"].append({"service": "order-service", "trace": trace, "id": pay_client_id, "parent": order_root,
                             "name": "POST", "kind": SPAN_CLIENT, "start": pay_start,
                             "end": pay_start + timedelta(milliseconds=pay_total),
                             "attrs": {"http.request.method": "POST", "url.full": "http://payment-service/payments",
                                       "server.address": "payment-service", "http.response.status_code": pay_status},
                             "error": "HTTP 500" if pay_status >= 500 else None, "events": []})
        o_cursor = pay_start + timedelta(milliseconds=pay_total)
        o_children += pay_total + 1
        ok = pay_status < 400
        status = 201 if ok else 402 if pay_status == 402 else 502
        error, events = None, None
        if ok:
            # publish the event; report-worker consumes it a moment later
            producer = self.span(out, "order-service", trace, order_root, "order-events publish", SPAN_PRODUCER,
                                 o_cursor, self.dur(2),
                                 {"messaging.system": "kafka", "messaging.destination.name": "order-events",
                                  "messaging.operation.type": "publish"})
            o_children += 2
            consume_at = o_cursor + timedelta(milliseconds=self.dur(40, 0.6))
            cid = self.ids(8)
            fact_ms = self.dur(9)
            self.db(out, "report-worker", trace, cid, "warehouse", "INSERT", "order_facts",
                    "INSERT INTO order_facts (order_id, day, total) VALUES (%d, '2026-12-01', 0)" % order_id,
                    consume_at + timedelta(milliseconds=1), fact_ms)
            out["spans"].append({"service": "report-worker", "trace": trace, "id": cid, "parent": producer["id"],
                                 "name": "order-events process", "kind": SPAN_CONSUMER, "start": consume_at,
                                 "end": consume_at + timedelta(milliseconds=fact_ms + 3),
                                 "attrs": {"messaging.system": "kafka", "messaging.destination.name": "order-events",
                                           "messaging.operation.type": "process"}, "error": None, "events": []})
        elif status == 502:
            error = "Payment service failed"
            events = self.exception(o_cursor, "com.shop.order.PaymentUnavailableException",
                                    "payment-service returned 500 for order ord-%d" % order_id,
                                    ["com.shop.order.CheckoutService.pay(CheckoutService.java:73)",
                                     "com.shop.order.OrderController.create(OrderController.java:41)"])
        o_total = o_children + self.dur(4)
        order_span = {"service": "order-service", "trace": trace, "id": order_root, "parent": None, "name": "POST /orders",
                      "kind": SPAN_SERVER, "start": call_start + timedelta(milliseconds=1),
                      "end": call_start + timedelta(milliseconds=1 + o_total),
                      "attrs": {"http.request.method": "POST", "http.route": "/orders", "url.path": "/orders",
                                "http.response.status_code": status, "server.address": "order-service"},
                      "error": error, "events": events or []}
        gw_client = self.ids(8)
        order_span["parent"] = gw_client
        out["spans"].append(order_span)
        if ok:
            self.log(out, "order-service", order_span["end"], "INFO", "Order ord-%d placed" % order_id, order_span)
        call_ms = o_total + 3
        out["spans"].append({"service": "web-gateway", "trace": trace, "id": gw_client, "parent": gw_id,
                             "name": "POST", "kind": SPAN_CLIENT, "start": call_start,
                             "end": call_start + timedelta(milliseconds=call_ms),
                             "attrs": {"http.request.method": "POST", "url.full": "http://order-service/orders",
                                       "server.address": "order-service", "http.response.status_code": status},
                             "error": "HTTP %d" % status if status >= 500 else None, "events": []})
        gw_total = call_ms + self.dur(5)
        gw = {"service": "web-gateway", "trace": trace, "id": gw_id, "parent": None, "name": "POST /api/checkout",
              "kind": SPAN_SERVER, "start": at, "end": at + timedelta(milliseconds=gw_total),
              "attrs": {"http.request.method": "POST", "http.route": "/api/checkout", "url.path": "/api/checkout",
                        "http.response.status_code": status, "server.address": "web-gateway"},
              "error": "Upstream order-service failed" if status >= 500 else None, "events": []}
        out["spans"].append(gw)
        if status >= 500:
            self.log(out, "web-gateway", gw["end"], "ERROR", "Checkout failed: order-service answered %d" % status, gw)

    def product_page(self, out, at):
        trace = self.ids(16)
        sku = "SKU-%04d" % self.rng.randint(1, 2400)
        gw_id, gw_client, inv_id = self.ids(8), self.ids(8), self.ids(8)
        call_start = at + timedelta(milliseconds=self.dur(2))
        cursor = call_start + timedelta(milliseconds=1)
        children = 0.0
        q_ms = self.dur(5)
        self.db(out, "inventory-service", trace, inv_id, "inventory", "SELECT", "stock",
                "SELECT sku, warehouse, quantity FROM stock WHERE sku = '%s'" % sku, cursor, q_ms)
        cursor += timedelta(milliseconds=q_ms)
        children += q_ms
        status, error, events = 200, None, None
        down = self.supplier_down(at)
        if self.rng.random() < (0.65 if down else 0.3):  # cache miss: ask the supplier
            if down:
                s_ms = self.dur(2600, 0.4)
                s_status = 503 if self.rng.random() < 0.7 else 504
            else:
                s_ms, s_status = self.dur(95, 0.3), 200
            self.http_client(out, "inventory-service", trace, inv_id, "GET",
                             "https://supplier.example.net/v2/availability?sku=" + sku, cursor, s_ms, s_status,
                             peer="supplier-api", error=("HTTP %d" % s_status) if s_status >= 500 else None)
            cursor += timedelta(milliseconds=s_ms)
            children += s_ms
            if s_status >= 500:
                status = 503
                error = "Supplier availability unavailable"
                events = self.exception(cursor, "requests.exceptions.HTTPError",
                                        "%d Server Error: Service Unavailable for url: https://supplier.example.net/v2/availability"
                                        % s_status, ["inventory/supplier.py, line 61, in availability",
                                                     "inventory/api.py, line 118, in get_stock"])
        inv_total = children + self.dur(3)
        inv = {"service": "inventory-service", "trace": trace, "id": inv_id, "parent": gw_client,
               "name": "GET /stock/{sku}", "kind": SPAN_SERVER, "start": call_start + timedelta(milliseconds=1),
               "end": call_start + timedelta(milliseconds=1 + inv_total),
               "attrs": {"http.request.method": "GET", "http.route": "/stock/{sku}", "url.path": "/stock/" + sku,
                         "http.response.status_code": status, "server.address": "inventory-service"},
               "error": error, "events": events or []}
        out["spans"].append(inv)
        if status >= 500:
            self.log(out, "inventory-service", inv["end"], "ERROR",
                     "Supplier API unavailable while checking %s; returning 503" % sku, inv)
        elif self.rng.random() < 0.05:
            self.log(out, "inventory-service", inv["end"], "INFO", "Stock for %s served from cache" % sku, inv)
        call_ms = inv_total + 2
        gw_status = 200 if status < 500 else 503
        out["spans"].append({"service": "web-gateway", "trace": trace, "id": gw_client, "parent": gw_id, "name": "GET",
                             "kind": SPAN_CLIENT, "start": call_start, "end": call_start + timedelta(milliseconds=call_ms),
                             "attrs": {"http.request.method": "GET", "url.full": "http://inventory-service/stock/" + sku,
                                       "server.address": "inventory-service", "http.response.status_code": status},
                             "error": "HTTP %d" % status if status >= 500 else None, "events": []})
        total = call_ms + self.dur(4)
        out["spans"].append({"service": "web-gateway", "trace": trace, "id": gw_id, "parent": None,
                             "name": "GET /api/products/{id}", "kind": SPAN_SERVER, "start": at,
                             "end": at + timedelta(milliseconds=total),
                             "attrs": {"http.request.method": "GET", "http.route": "/api/products/{id}",
                                       "url.path": "/api/products/" + sku, "http.response.status_code": gw_status,
                                       "server.address": "web-gateway"},
                             "error": "Upstream inventory-service failed" if gw_status >= 500 else None, "events": []})

    def order_status(self, out, at, caller="web-gateway", route="/api/orders/{id}"):
        trace = self.ids(16)
        order_id = self.rng.randint(40000, self.counter)
        root, client, srv = self.ids(8), self.ids(8), self.ids(8)
        call_start = at + timedelta(milliseconds=self.dur(2))
        q_ms = self.dur(4)
        missing = self.rng.random() < 0.04
        self.db(out, "order-service", trace, srv, "shop", "SELECT", "orders",
                "SELECT id, status, total, updated_at FROM orders WHERE id = %d" % order_id,
                call_start + timedelta(milliseconds=1.5), q_ms)
        status = 404 if missing else 200
        o_ms = q_ms + self.dur(3)
        o = self.server(out, "order-service", trace, client, "GET", "/orders/{id}", "/orders/%d" % order_id,
                        call_start + timedelta(milliseconds=1), o_ms, status, sid=srv)
        if missing:
            self.log(out, "order-service", o["end"], "WARN", "Order ord-%d not found" % order_id, o)
        self.http_client(out, caller, trace, root, "GET", "http://order-service/orders/%d" % order_id, call_start,
                         o_ms + 2, status, sid=client)
        path = route.replace("{id}", str(order_id))
        self.server(out, caller, trace, None, "GET", route, path, at, o_ms + 2 + self.dur(4), status, sid=root)

    def mobile(self, out, at):
        trace = self.ids(16)
        root, client, srv = self.ids(8), self.ids(8), self.ids(8)
        user = self.rng.randint(1, 250000)
        login = self.rng.random() < 0.3
        call_start = at + timedelta(milliseconds=self.dur(2))
        cursor = call_start + timedelta(milliseconds=1)
        q_ms = self.dur(6)
        self.db(out, "user-service", trace, srv, "users", "SELECT", "users",
                "SELECT id, name, plan FROM users WHERE id = %d" % user, cursor, q_ms)
        u_ms = q_ms
        if login:
            w_ms = self.dur(5)
            self.db(out, "user-service", trace, srv, "users", "UPDATE", "sessions",
                    "UPDATE sessions SET last_seen = now() WHERE user_id = %d" % user,
                    cursor + timedelta(milliseconds=q_ms), w_ms)
            u_ms += w_ms
        bad_login = login and self.rng.random() < 0.06
        u_route, u_method = ("/sessions", "POST") if login else ("/users/{id}", "GET")
        u_status = 401 if bad_login else 201 if login else 200
        u_ms += self.dur(3)
        u = self.server(out, "user-service", trace, client, u_method, u_route,
                        "/sessions" if login else "/users/%d" % user, call_start + timedelta(milliseconds=1), u_ms,
                        u_status, sid=srv)
        if bad_login:
            self.log(out, "user-service", u["end"], "WARN", "Login rejected for user %d: wrong password" % user, u)
        self.http_client(out, "mobile-bff", trace, root, u_method,
                         "http://user-service" + ("/sessions" if login else "/users/%d" % user), call_start, u_ms + 2,
                         u_status, sid=client)
        bff_ms = u_ms + 2 + self.dur(6)
        route = "/v1/login" if login else "/v1/home"
        self.server(out, "mobile-bff", trace, None, "POST" if login else "GET", route, route, at, bff_ms,
                    401 if bad_login else 200, sid=root)
        if not login and self.rng.random() < 0.35:
            # the home screen also shows the latest order (a call into the Shop application)
            self.order_status(out, at + timedelta(milliseconds=bff_ms + 1), caller="mobile-bff",
                              route="/v1/orders/{id}")

    def report_job(self, out, at):
        trace = self.ids(16)
        root = self.ids(8)
        q_ms = self.dur(420, 0.25)
        self.db(out, "report-worker", trace, root, "warehouse", "SELECT", "order_facts",
                "SELECT day, count(*), sum(total) FROM order_facts WHERE day >= '2026-11-01' GROUP BY day",
                at + timedelta(milliseconds=2), q_ms)
        job = self.span(out, "report-worker", trace, None, "daily-sales-rollup", SPAN_INTERNAL, at, q_ms + 15,
                        {"job.name": "daily-sales-rollup"}, sid=root)
        self.log(out, "report-worker", job["end"], "INFO", "daily-sales-rollup finished in %.0f ms" % (q_ms + 15), job)

    # -- one slice of time -----------------------------------------------------------------
    def generate(self, start, seconds):
        out = {"spans": [], "logs": [], "metrics": []}
        flows = [(self.checkout, 14), (self.product_page, 30), (self.order_status, 18)]
        mobile_rate = 4.0 if self.mobile_drop(start) else 36
        flows.append((self.mobile, mobile_rate))
        for flow, per_minute in flows:
            for _ in range(self.count(per_minute, seconds)):
                flow(out, start + timedelta(seconds=self.rng.uniform(0, seconds)))
        # the rollup job runs every five minutes
        minute = start.replace(second=0, microsecond=0)
        t = minute
        while t < start + timedelta(seconds=seconds):
            if t >= start and t.minute % 5 == 0:
                self.report_job(out, t + timedelta(seconds=7))
            t += timedelta(minutes=1)
        self.metrics(out, start, seconds)
        return out

    def metrics(self, out, start, seconds):
        """One reading per series at half past every minute inside the slice, as an exporter would."""
        end = start + timedelta(seconds=seconds)
        t = start.replace(second=30, microsecond=0)
        if t < start:
            t += timedelta(minutes=1)
        while t < end:
            self.metrics_at(out, t)
            t += timedelta(minutes=1)

    def metrics_at(self, out, t):
        for service in sorted(JVM_SERVICES):
            broken = service == "payment-service" and self.payment_broken(t)
            cpu = self.rng.uniform(0.55, 0.85) if broken else self.rng.uniform(0.08, 0.22)
            heap = self.rng.uniform(0.55, 0.7) if broken else self.rng.uniform(0.3, 0.45)
            used = min(20.0, self.rng.uniform(19, 20)) if broken else float(self.rng.randint(1, 5))
            pending = float(self.rng.randint(8, 25)) if broken else 0.0
            pool = {"db.client.connection.pool.name": "HikariPool-1"}
            for name, unit, value, attrs in [
                ("jvm.cpu.recent_utilization", "1", cpu, {}),
                ("jvm.memory.used", "By", heap * 1073741824, {"jvm.memory.type": "heap"}),
                ("jvm.memory.limit", "By", 1073741824.0, {"jvm.memory.type": "heap"}),
                ("jvm.thread.count", "{thread}", float(self.rng.randint(38, 46) + (40 if broken else 0)), {}),
                ("jvm.class.count", "{class}", 14212.0, {}),
                ("db.client.connection.count", "{connection}", used, dict(pool, **{"db.client.connection.state": "used"})),
                ("db.client.connection.count", "{connection}", 20.0 - used, dict(pool, **{"db.client.connection.state": "idle"})),
                ("db.client.connection.max", "{connection}", 20.0, pool),
                ("db.client.connection.pending_requests", "{request}", pending, pool),
            ]:
                out["metrics"].append({"service": service, "name": name, "unit": unit, "points": [(t, value, attrs)]})


# --------------------------------------------------------------------------------------------
# PulseOps API
# --------------------------------------------------------------------------------------------


class Api:
    def __init__(self, base):
        self.base = base.rstrip("/")
        self.token = None

    def call(self, method, path, body=None, expect=(200, 201, 202, 204)):
        data = None if body is None else json.dumps(body).encode("utf-8")
        req = urllib.request.Request(self.base + path, data=data, method=method)
        req.add_header("Accept", "application/json")
        if data is not None:
            req.add_header("Content-Type", "application/json")
        if self.token:
            req.add_header("Authorization", "Bearer " + self.token)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                text = resp.read().decode("utf-8")
                return resp.status, (json.loads(text) if text else None)
        except urllib.error.HTTPError as e:
            text = e.read().decode("utf-8", "replace")
            try:
                payload = json.loads(text)
            except ValueError:
                payload = {"message": text[:200]}
            if e.code in expect:
                return e.code, payload
            raise SystemExit("PulseOps answered %d to %s %s: %s" % (e.code, method, path,
                                                                    payload.get("message", payload)))
        except urllib.error.URLError as e:
            raise SystemExit("Cannot reach PulseOps at %s (%s). Is the backend running? "
                             "Pass --url if it is on another port." % (self.base, e.reason))

    def reachable(self):
        """Any HTTP answer will do: through the Docker web container /actuator is not forwarded."""
        try:
            urllib.request.urlopen(self.base + "/actuator/health", timeout=10).read()
        except urllib.error.HTTPError:
            pass
        except urllib.error.URLError as e:
            raise SystemExit("Cannot reach PulseOps at %s (%s). Is it running? "
                             "Pass --url if it is on another address." % (self.base, e.reason))

    def ingest(self, path, key, payload, content_type="application/x-protobuf"):
        body = gzip.compress(payload)
        for attempt in range(6):
            req = urllib.request.Request(self.base + path, data=body, method="POST")
            req.add_header("Content-Type", content_type)
            req.add_header("Content-Encoding", "gzip")
            req.add_header("X-PulseOps-Key", key)
            try:
                with urllib.request.urlopen(req, timeout=60) as resp:
                    return partial_success(resp.read())
            except urllib.error.HTTPError as e:
                if e.code in (429, 503):
                    wait = int(e.headers.get("Retry-After") or 5)
                    print("  PulseOps is busy (%d); waiting %d s" % (e.code, wait))
                    time.sleep(min(wait, 30))
                    continue
                raise SystemExit("Telemetry rejected (%d) at %s: %s" % (e.code, path, e.read()[:300]))
            except urllib.error.URLError as e:
                if attempt < 5:
                    time.sleep(3)
                    continue
                raise SystemExit("Lost the connection to PulseOps: %s" % e.reason)
        raise SystemExit("PulseOps stayed busy; try again in a minute.")


def find(items, name):
    for item in items or []:
        if item.get("name") == name:
            return item
    return None


def setup(api):
    status, _ = api.call("POST", "/api/v1/auth/register",
                         {"email": DEMO_EMAIL, "password": DEMO_PASSWORD, "fullName": "Demo User"},
                         expect=(200, 201, 202, 409))
    if status == 202:
        print("Registered %s (email verification is on: verify it from the backend log, then run again)" % DEMO_EMAIL)
    status, login = api.call("POST", "/api/v1/auth/login", {"email": DEMO_EMAIL, "password": DEMO_PASSWORD},
                             expect=(200, 401, 403))
    if status == 401:
        raise SystemExit("Sign-in as %s failed: the account exists with another password." % DEMO_EMAIL)
    if status == 403:
        raise SystemExit("Sign-in refused (%s). Start the backend with PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false."
                         % login.get("message"))
    api.token = login["accessToken"]

    _, orgs = api.call("GET", "/api/v1/organizations")
    org = find(orgs, ORG_NAME)
    if not org:
        _, org = api.call("POST", "/api/v1/organizations", {"name": ORG_NAME})
        print("Created organization '%s'" % ORG_NAME)
    o = "/api/v1/organizations/" + org["id"]

    _, page = api.call("GET", o + "/projects?size=100")
    keys, services, last_seen = {}, {}, None
    stamp = datetime.now().strftime("%Y-%m-%d %H:%M")
    for app in APPS:
        project = find(page["content"], app["name"])
        if not project:
            body = {k: app[k] for k in ("name", "description", "techStack", "environment", "region", "applicationType")}
            _, project = api.call("POST", o + "/projects", body)
            print("Created application '%s'" % app["name"])
        _, existing = api.call("GET", "%s/projects/%s/services?size=100" % (o, project["id"]))
        for name, tech, description, _lang, _version in app["services"]:
            service = find(existing["content"], name)
            if not service:
                _, service = api.call("POST", "%s/projects/%s/services" % (o, project["id"]),
                                      {"name": name, "technology": tech, "description": description})
                print("  created service %s" % name)
            if service.get("status") == "ARCHIVED":
                api.call("POST", "%s/services/%s/restore" % (o, service["id"]))
            api.call("PUT", "%s/services/%s/integration" % (o, service["id"]), {"type": "OTLP"})
            services[name] = service["id"]
            seen = (service.get("connection") or {}).get("lastTelemetryAt")
            if seen:
                seen = parse_time(seen)
                last_seen = seen if last_seen is None or seen > last_seen else last_seen
        _, credential = api.call("POST", "%s/projects/%s/credentials" % (o, project["id"]),
                                 {"name": "demo data %s" % stamp, "expiresInDays": 7})
        keys[app["name"]] = credential["key"]

    alerts(api, o, services)
    slos(api, o, services)
    return o, keys, services, last_seen


def parse_time(text):
    """ISO-8601 from the API ("...T09:00:00.123456789Z") as an aware datetime, on Python 3.8+."""
    text = text.strip().replace("Z", "+00:00")
    if "." in text:  # older Pythons accept at most 6 fraction digits
        head, rest = text.split(".", 1)
        n = 0
        while n < len(rest) and rest[n].isdigit():
            n += 1
        text = head + "." + rest[:n][:6].ljust(6, "0") + rest[n:]
    parsed = datetime.fromisoformat(text)
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=timezone.utc)


def payment_versions(api, o, service_id):
    """Continue from the version a previous run left running: before, bad release, fix."""
    _, listing = api.call("GET", "%s/deployments?serviceId=%s&limit=1" % (o, service_id))
    latest = (listing or {}).get("deployments") or []
    if not latest:
        return "2.4.0", "2.5.0", "2.5.1"
    current = latest[0]["version"]
    parts = current.split(".")
    try:
        major, minor = int(parts[0]), int(parts[1])
    except (ValueError, IndexError):
        major, minor = 2, 5
    return current, "%d.%d.0" % (major, minor + 1), "%d.%d.1" % (major, minor + 1)


def alerts(api, o, services):
    _, channels = api.call("GET", o + "/alerts/channels")
    channel = find(channels, "Demo on-call (email)")
    if not channel:
        _, channel = api.call("POST", o + "/alerts/channels",
                              {"name": "Demo on-call (email)", "type": "email", "target": DEMO_EMAIL})
        print("Created alert channel 'Demo on-call (email)' (the dev backend writes emails to its log)")
    _, rules = api.call("GET", o + "/alerts/rules")
    wanted = [
        {"name": "Payment errors above 5%", "metric": "error_rate", "operator": "gt", "threshold": 5,
         "serviceId": services["payment-service"], "severity": "high",
         "description": "More than 5% of payment requests fail with a server error."},
        {"name": "Checkout slower than 1 s (p95)", "metric": "p95_latency", "operator": "gt", "threshold": 1000,
         "serviceId": services["web-gateway"], "severity": "medium",
         "description": "The storefront gateway's p95 response time is above one second."},
        {"name": "Any incident opened", "metric": "incident_opened", "severity": "high",
         "description": "Tell the on-call channel whenever PulseOps opens an incident."},
    ]
    for rule in wanted:
        if find(rules, rule["name"]):
            continue
        body = dict(rule, windowSeconds=300, enabled=True, minRequests=20, notifyOnResolve=True,
                    channelIds=[channel["id"]])
        api.call("POST", o + "/alerts/rules", body)
        print("Created alert rule '%s'" % rule["name"])


def slos(api, o, services):
    """Service level objectives the live incidents visibly spend, with burn-rate alerts on one."""
    _, listing = api.call("GET", o + "/slos")
    existing = (listing or {}).get("slos") or []
    wanted = [
        {"name": "Checkout availability", "serviceId": services["web-gateway"], "objective": "availability",
         "targetPercent": 99.5, "windowDays": 7, "httpMethod": "POST", "routeTemplate": "/api/checkout",
         "description": "Customers can place orders."},
        {"name": "Payments availability", "serviceId": services["payment-service"], "objective": "availability",
         "targetPercent": 99.9, "windowDays": 30},
        {"name": "Order pages within 1 s", "serviceId": services["web-gateway"], "objective": "latency",
         "targetPercent": 95, "latencyThresholdMs": 1000, "windowDays": 7, "httpMethod": "GET",
         "routeTemplate": "/api/orders/{id}"},
    ]
    for slo in wanted:
        if find(existing, slo["name"]):
            continue
        _, created = api.call("POST", o + "/slos", slo)
        print("Created SLO '%s'" % slo["name"])
        if slo["name"] == "Payments availability":
            _, channels = api.call("GET", o + "/alerts/channels")
            channel = find(channels, "Demo on-call (email)")
            api.call("POST", "%s/slos/%s/recommended-alerts" % (o, created["slo"]["id"]),
                     {"channelIds": [channel["id"]] if channel else []})
            print("  with fast- and slow-burn alerts")


# --------------------------------------------------------------------------------------------
# Sending
# --------------------------------------------------------------------------------------------


def send(api, keys, world, data, at):
    """Splits a slice of generated telemetry by application and sends traces, logs and metrics."""
    rejected = 0
    for app in APPS:
        names = [s[0] for s in app["services"]]
        resources = {n: world.resource(n, at) for n in names}
        spans = {n: [s for s in data["spans"] if s["service"] == n] for n in names}
        logs = {n: [r for r in data["logs"] if r["service"] == n] for n in names}
        metrics = {n: [m for m in data["metrics"] if m["service"] == n] for n in names}
        key = keys[app["name"]]
        for path, items, encode in (("/otlp/v1/traces", spans, encode_span),
                                    ("/otlp/v1/logs", logs, encode_log),
                                    ("/otlp/v1/metrics", metrics,
                                     lambda m: encode_gauge(m["name"], m["unit"], m["points"]))):
            if not any(items.values()):
                continue
            result = api.ingest(path, key, export_request(items, encode, resources))
            if result and result[0]:
                rejected += result[0]
                print("  %s: %d item(s) not accepted: %s" % (path, result[0], result[1]))
    return rejected


def announce(api, keys, service, version, description, commit, at):
    body = {"service": service, "version": version, "environment": SERVICE_ENV[service], "description": description,
            "commitSha": commit, "deployedAt": at.strftime("%Y-%m-%dT%H:%M:%SZ")}
    req = urllib.request.Request(api.base + "/api/v1/ingest/v1/deployments", data=json.dumps(body).encode("utf-8"),
                                 method="POST")
    req.add_header("Content-Type", "application/json")
    req.add_header("X-PulseOps-Key", keys[SERVICE_APP[service]])
    try:
        urllib.request.urlopen(req, timeout=30).read()
        print("  pipeline announced %s %s: %s" % (service, version, description))
    except urllib.error.HTTPError as e:
        print("  deployment announcement for %s %s not recorded (%d)" % (service, version, e.code))


def play(api, keys, world, versions, start, end, live):
    """The incident timeline from start to end in 15-second slices: in real time when live, else at once."""
    announced = set()
    last = start
    step = 15
    while last < end:
        target = last + timedelta(seconds=step)
        if live:
            delay = (target - datetime.now(timezone.utc)).total_seconds()
            if delay > 0:
                time.sleep(delay)
        minute = world.minute_of(last)
        if minute >= DEPLOY_BAD and "bad" not in announced:
            announced.add("bad")
            announce(api, keys, "payment-service", versions[1], "Faster checkout: new payment lookup query",
                     "c0ffee42", last)
        if minute >= DEPLOY_FIX and "fix" not in announced:
            announced.add("fix")
            announce(api, keys, "payment-service", versions[2], "Add index on payments(order_id, status)",
                     "a11ce5ed", last)
        send(api, keys, world, world.generate(last, step), last)
        last = target
        state = []
        if world.payment_broken(last):
            state.append("payments failing")
        if world.supplier_down(last):
            state.append("supplier down")
        if world.mobile_drop(last):
            state.append("mobile traffic down")
        sys.stdout.write("\r  minute %4.1f of %d  %-60s" % (world.minute_of(last), round((end - start).total_seconds() / 60),
                                                           ", ".join(state) or "all healthy"))
        sys.stdout.flush()


def main():
    parser = argparse.ArgumentParser(description="Load PulseOps with demo applications, history and live incidents.")
    parser.add_argument("--url", default=os.environ.get("PULSEOPS_BACKEND_URL", "http://localhost:8080"),
                        help="backend address (default: PULSEOPS_BACKEND_URL or http://localhost:8080)")
    parser.add_argument("--history-minutes", type=int, default=150, help="normal history to load first (30-1440)")
    parser.add_argument("--live-minutes", type=int, default=30, help="live minutes with incidents (0 = none)")
    parser.add_argument("--past-incidents", action="store_true",
                        help="load the incidents as the last 30 minutes of history, at once, instead of live; "
                             "then find them with Replay")
    args = parser.parse_args()

    host = urllib.parse.urlparse(args.url).hostname
    if host not in ("localhost", "127.0.0.1", "::1"):
        raise SystemExit("This script creates an account with a published password: run it only against PulseOps "
                         "on this machine (got %s)." % host)
    history = max(30, min(args.history_minutes, 1440))
    incident_minutes = 30 if args.past_incidents else 0

    api = Api(args.url)
    api.reachable()
    print("PulseOps is up at %s" % args.url)
    o, keys, services, last_seen = setup(api)

    now = datetime.now(timezone.utc).replace(microsecond=0)
    versions = payment_versions(api, o, services["payment-service"])
    # The incident timeline starts here: now for a live run, 30 minutes ago for --past-incidents.
    timeline = now - timedelta(minutes=incident_minutes)
    start = timeline - timedelta(minutes=history)
    first_run = last_seen is None or last_seen < start
    if not first_run:
        # Earlier demo data is still in the window: only fill the gap, so no minute counts twice.
        start = last_seen + timedelta(seconds=1)
    world = World(live_start=timeline, payment_versions=versions, first_run=first_run)

    minutes = (timeline - start).total_seconds() / 60.0
    if minutes >= 1:
        if first_run:
            print("Loading %d minutes of normal history..." % round(minutes))
        else:
            print("Demo data from an earlier run found: filling the last %d minutes only." % round(minutes))
        t, loaded = start, 0.0
        while t < timeline:
            seconds = min(300.0, (timeline - t).total_seconds())
            send(api, keys, world, world.generate(t, seconds), t)
            loaded += seconds / 60.0
            sys.stdout.write("\r  %3.0f of %d minutes" % (loaded, round(minutes)))
            sys.stdout.flush()
            t += timedelta(seconds=seconds)
        print("\nHistory loaded.")
    if first_run and history >= 60:
        announce(api, keys, "order-service", "1.8.0", "Show delivery estimates on the order page", "9f3c2e1a",
                 timeline - timedelta(minutes=60))

    if args.past_incidents:
        if timeline < start:
            print("Demo data already reaches into the last 30 minutes: wait half an hour, or use the live run.")
            return
        print("Loading the last 30 minutes with the three problems in them...")
        play(api, keys, world, versions, timeline, now, live=False)
        print("\nDone. Live detection only looks at the last few minutes, so it will not report these.")
        print("Find them with Replay: Anomalies > Replay a past period, from %s to %s UTC."
              % ((timeline - timedelta(minutes=30)).strftime("%H:%M"), now.strftime("%H:%M")))
        return

    if args.live_minutes <= 0:
        print("Done. Open the web app; data is processed within a few seconds.")
        return

    print("")
    print("Live run for %d minutes (Ctrl+C stops it; everything sent so far stays)." % args.live_minutes)
    print("  minute %2d  payment-service %s deployed: slow query, full connection pool, payment timeouts"
          % (DEPLOY_BAD, versions[1]))
    print("  minute %2d  supplier API outage: inventory-service slow and failing" % SUPPLIER_DOWN[0])
    print("  minute %2d  mobile-bff traffic falls by 90%%" % MOBILE_DROP[0])
    print("  minute %2d  payment-service %s fixes the query" % (DEPLOY_FIX, versions[2]))
    print("  minute %2d  all healthy again" % max(SUPPLIER_DOWN[1], MOBILE_DROP[1]))
    print("Anomalies appear 3-5 minutes after each problem starts; incidents follow on the next detection run.")
    try:
        play(api, keys, world, versions, now, now + timedelta(minutes=args.live_minutes), live=True)
    except KeyboardInterrupt:
        print("\nStopped.")
        return
    print("\nLive run finished.")


if __name__ == "__main__":
    main()
