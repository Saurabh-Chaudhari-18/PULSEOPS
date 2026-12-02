package com.pulseops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.alert.service.AlertEvaluator;
import com.pulseops.anomaly.service.AnomalyDetectionJob;
import com.pulseops.retention.service.RetentionService;
import com.pulseops.incident.service.IncidentCorrelator;
import com.pulseops.testsupport.OtlpTestData;
import com.pulseops.testsupport.StubMl;
import com.pulseops.testsupport.TestProperties;

import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * End-to-end customer journey against a real PostgreSQL, with the FULL application context:
 * Flyway migrations, Hibernate schema validation, both security filter chains, RLS tenant
 * wiring, the async telemetry processor and every module from Phases 3–6.
 *
 * <p>Runs only when PULSEOPS_TEST_DB_URL points at a disposable database (the app role must
 * NOT be a superuser or BYPASSRLS). Every run uses fresh random names, so it can be repeated.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "PULSEOPS_TEST_DB_URL", matches = ".+")
class FullJourneyIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final Pattern REFRESH_COOKIE = Pattern.compile("pulseops_refresh=([^;]+)");

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AnomalyDetectionJob detectionJob;

    @Autowired
    IncidentCorrelator correlator;

    @Autowired
    AlertEvaluator alertEvaluator;

    @Autowired
    RetentionService retentionService;

    /** Stand-in for the Python ML service: flags every service-level latency series. */
    static final StubMl STUB_ML = StubMl.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("pulseops.ml.base-url", STUB_ML::baseUrl);
        registry.add("pulseops.ml.shared-secret", () -> StubMl.SECRET);
        registry.add("pulseops.ml.detection-enabled", () -> "false");
        registry.add("pulseops.alerts.evaluation-enabled", () -> "false");
        registry.add("pulseops.retention.enabled", () -> "false");
        registry.add("spring.datasource.url", () -> System.getenv("PULSEOPS_TEST_DB_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("PULSEOPS_TEST_DB_USER", "pulseops_app"));
        registry.add("spring.datasource.password", () -> System.getenv("PULSEOPS_TEST_DB_PASSWORD"));
        registry.add("pulseops.security.jwt.secret", () -> TestProperties.TEST_JWT_SECRET);
        registry.add("pulseops.auth.require-email-verification", () -> "false");
        registry.add("pulseops.mail.dev-log-only", () -> "true");
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void customerCanOnboardAServiceAndSendTelemetry() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        // 1. Register + login (verification disabled for this test; covered by unit tests).
        Session alice = registerAndLogin("alice-" + suffix + "@it.test");

        // 2. Organization, project, service.
        String orgId = field(call(alice, post("/api/v1/organizations"),
                "{\"name\":\"Acme " + suffix + "\"}", 201), "id");
        String projectId = field(call(alice, post("/api/v1/organizations/" + orgId + "/projects"),
                "{\"name\":\"Shop\",\"environment\":\"production\",\"techStack\":\"Spring Boot\"}", 201), "id");
        JsonNode service = body(call(alice, post("/api/v1/organizations/" + orgId + "/projects/" + projectId
                + "/services"), "{\"name\":\"Order Service\",\"technology\":\"java_spring_boot\"}", 201));
        String serviceId = service.get("id").asText();
        assertThat(service.at("/connection/status").asText()).isEqualTo("NOT_CONNECTED");

        // 3. Onboarding: choose REST, issue a key. Still NOT connected — no data yet.
        String integrationPath = "/api/v1/organizations/" + orgId + "/services/" + serviceId + "/integration";
        JsonNode configured = body(call(alice, put(integrationPath), "{\"type\":\"REST_API\"}", 200));
        assertThat(configured.get("status").asText()).isEqualTo("WAITING_FOR_DATA");
        JsonNode issued = body(call(alice, post("/api/v1/organizations/" + orgId + "/projects/" + projectId
                + "/credentials"), "{\"name\":\"IT key\"}", 201));
        String key = issued.get("key").asText();
        String credentialId = issued.at("/credential/id").asText();
        assertThat(key).startsWith("po_");

        // 4. Send real telemetry → 202.
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        String batch = """
                {"service":"Order Service","events":[
                  {"type":"performance","name":"GET /orders/{id}","timestamp":"%1$s","httpMethod":"GET",
                   "path":"/orders/12345","statusCode":200,"durationMs":42.5,
                   "attributes":{"password":"hunter2","region":"ap-south-1"}},
                  {"type":"error","name":"PaymentDeclined","timestamp":"%1$s","message":"card 4111 1111 1111 1111 declined"}
                ]}""".formatted(now);
        mvc.perform(post("/api/v1/ingest/v1/events").header("X-PulseOps-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(batch))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(2));

        // 5. The async processor stores it and the service becomes CONNECTED.
        String connection = null;
        for (int i = 0; i < 50 && !"CONNECTED".equals(connection); i++) {
            Thread.sleep(200);
            connection = body(call(alice, get(integrationPath), null, 200)).get("status").asText();
        }
        assertThat(connection).isEqualTo("CONNECTED");

        // 6. Data landed — read under the org's tenant context (RLS), redacted and templated.
        UUID org = UUID.fromString(orgId);
        UUID svc = UUID.fromString(serviceId);
        TenantContext.callInOrganization(org, () -> {
            assertThat(jdbc.queryForObject("SELECT route_template FROM api_metrics WHERE service_id = ?",
                    String.class, svc)).isEqualTo("/orders/{id}");
            assertThat(jdbc.queryForObject(
                    "SELECT attributes->>'password' FROM telemetry_events WHERE service_id = ? AND event_type = 'performance'",
                    String.class, svc)).isEqualTo("[REDACTED]");
            assertThat(jdbc.queryForObject("SELECT message FROM application_logs WHERE service_id = ?",
                    String.class, svc)).isEqualTo("PaymentDeclined: card [REDACTED] declined");
            return null;
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM api_metrics WHERE service_id = ?", Long.class, svc))
                .as("without a tenant context RLS hides everything").isZero();

        // 7. Another customer cannot see Alice's organization (404, not 403).
        Session mallory = registerAndLogin("mallory-" + suffix + "@it.test");
        call(mallory, get("/api/v1/organizations/" + orgId), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/projects"), null, 404);

        // 8. Revoked keys stop working immediately.
        call(alice, post("/api/v1/organizations/" + orgId + "/credentials/" + credentialId + "/revoke"), null, 200);
        mvc.perform(post("/api/v1/ingest/v1/events").header("X-PulseOps-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(batch))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("CREDENTIAL_REVOKED"));

        // 9. User JWTs are not accepted on the ingestion path.
        mvc.perform(post("/api/v1/ingest/v1/events").header("Authorization", "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content(batch))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIAL"));
    }

    @Test
    void openTelemetryJavaAgentExportsBecomeTracesLogsDbCallsAndMetrics() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Session carol = registerAndLogin("carol-" + suffix + "@it.test");
        String orgId = field(call(carol, post("/api/v1/organizations"),
                "{\"name\":\"Otel " + suffix + "\"}", 201), "id");
        String projectId = field(call(carol, post("/api/v1/organizations/" + orgId + "/projects"),
                "{\"name\":\"Shop\",\"environment\":\"production\"}", 201), "id");
        String serviceId = field(call(carol, post("/api/v1/organizations/" + orgId + "/projects/" + projectId
                + "/services"), "{\"name\":\"checkout\",\"technology\":\"java_spring_boot\"}", 201), "id");
        String integrationPath = "/api/v1/organizations/" + orgId + "/services/" + serviceId + "/integration";
        call(carol, put(integrationPath), "{\"type\":\"JAVA_AGENT\"}", 200);
        JsonNode guide = body(call(carol, get(integrationPath + "/instructions?type=JAVA_AGENT"), null, 200));
        assertThat(guide.get("available").asBoolean()).isTrue();
        String key = body(call(carol, post("/api/v1/organizations/" + orgId + "/projects/" + projectId
                + "/credentials"), "{\"name\":\"agent key\"}", 201)).get("key").asText();

        // 1. Traces (gzip, as configured by the guide). One resource names a service that does not exist.
        //    Two and a half minutes back, so the data's minute is complete for replay (step 16).
        Instant start = Instant.now().minusSeconds(150).truncatedTo(ChronoUnit.MILLIS);
        byte[] traces = OtlpTestData.traces(
                OtlpTestData.orderRequest(OtlpTestData.javaAgentResource("checkout"), start),
                OtlpTestData.orderRequest(OtlpTestData.javaAgentResource("ghost"), start)).toByteArray();
        MvcResult exported = mvc.perform(post("/otlp/v1/traces").header("X-PulseOps-Key", key)
                        .header("Content-Encoding", "gzip")
                        .contentType("application/x-protobuf").content(OtlpTestData.gzip(traces)))
                .andExpect(status().isOk())
                .andReturn();
        ExportTraceServiceResponse traceResponse =
                ExportTraceServiceResponse.parseFrom(exported.getResponse().getContentAsByteArray());
        assertThat(traceResponse.getPartialSuccess().getRejectedSpans()).isEqualTo(2);
        assertThat(traceResponse.getPartialSuccess().getErrorMessage()).contains("ghost");

        // 2. Logs and metrics.
        mvc.perform(post("/otlp/v1/logs").header("X-PulseOps-Key", key).contentType("application/x-protobuf")
                        .content(OtlpTestData.logs(OtlpTestData.javaAgentResource("checkout"), start).toByteArray()))
                .andExpect(status().isOk());
        Instant minute = start.truncatedTo(ChronoUnit.MINUTES);
        mvc.perform(post("/otlp/v1/metrics").header("X-PulseOps-Key", key).contentType("application/x-protobuf")
                        .content(OtlpTestData.metrics(OtlpTestData.javaAgentResource("checkout"), minute)
                                .toByteArray()))
                .andExpect(status().isOk());

        // 3. Wire-format errors are protobuf google.rpc.Status bodies; JSON is refused.
        mvc.perform(post("/otlp/v1/traces").header("X-PulseOps-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(post("/otlp/v1/traces").header("X-PulseOps-Key", "po_" + "A".repeat(43))
                        .contentType("application/x-protobuf").content(traces))
                .andExpect(status().isUnauthorized())
                .andExpect(result -> assertThat(result.getResponse().getContentType())
                        .startsWith("application/x-protobuf"));

        // 4. The agent's data is processed; the service becomes CONNECTED.
        String connection = null;
        for (int i = 0; i < 50 && !"CONNECTED".equals(connection); i++) {
            Thread.sleep(200);
            connection = body(call(carol, get(integrationPath), null, 200)).get("status").asText();
        }
        assertThat(connection).isEqualTo("CONNECTED");

        // 5. A retried export (same span IDs) does not duplicate spans.
        mvc.perform(post("/otlp/v1/traces").header("X-PulseOps-Key", key).contentType("application/x-protobuf")
                        .content(OtlpTestData.traces(OtlpTestData.orderRequest(
                                OtlpTestData.javaAgentResource("checkout"), start)).toByteArray()))
                .andExpect(status().isOk());
        Thread.sleep(1000);

        UUID org = UUID.fromString(orgId);
        UUID svc = UUID.fromString(serviceId);
        TenantContext.callInOrganization(org, () -> {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM distributed_traces WHERE service_id = ?",
                    Long.class, svc)).as("2 spans, retry deduplicated").isEqualTo(2L);
            assertThat(jdbc.queryForObject("SELECT attributes->>'http.request.header.authorization' "
                    + "FROM distributed_traces WHERE service_id = ? AND kind = 'SERVER'", String.class, svc))
                    .isEqualTo("[REDACTED]");
            assertThat(jdbc.queryForObject("SELECT operation FROM database_operations WHERE service_id = ? LIMIT 1",
                    String.class, svc)).isEqualTo("SELECT * FROM orders WHERE id = ?");
            assertThat(jdbc.queryForObject("SELECT sum(error_count) FROM api_metrics WHERE service_id = ? "
                    + "AND route_template = '/orders/{id}'", Long.class, svc)).isPositive();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM application_logs WHERE service_id = ? "
                    + "AND message LIKE 'java.sql.SQLTransientConnectionException%'", Long.class, svc)).isPositive();
            assertThat(jdbc.queryForObject("SELECT message FROM application_logs WHERE service_id = ? AND level = 'WARN'",
                    String.class, svc)).isEqualTo("Payment retry for card [REDACTED]");
            assertThat(jdbc.queryForObject("SELECT sample_count FROM metric_points WHERE service_id = ? "
                    + "AND name = 'jvm.memory.used'", Long.class, svc)).isEqualTo(2L);
            return null;
        });

        // 6. Monitoring APIs (Phase 9) read the same data back, percentiles from histograms.
        String monitoring = "/api/v1/organizations/" + orgId + "/services/" + serviceId + "/monitoring";
        JsonNode summary = body(call(carol, get(monitoring + "/summary"), null, 200));
        for (int i = 0; i < 25 && summary.get("requests").asLong() < 2; i++) {   // retried export may lag
            Thread.sleep(200);
            summary = body(call(carol, get(monitoring + "/summary"), null, 200));
        }
        assertThat(summary.get("requests").asLong()).as("original export + retry").isEqualTo(2);
        assertThat(summary.get("serverErrors").asLong()).isEqualTo(2);
        assertThat(summary.get("errorRate").asDouble()).isEqualTo(1.0);
        assertThat(summary.get("p95Ms").asDouble()).as("capped at the observed max").isEqualTo(120.0);
        assertThat(summary.get("statusClasses").get("5xx").asLong()).isEqualTo(2);
        assertThat(summary.get("connectionStatus").asText()).isEqualTo("CONNECTED");
        assertThat(summary.get("health").get("status").asText()).as("2 requests: too few to judge")
                .isEqualTo("HEALTHY");

        JsonNode endpoints = body(call(carol, get(monitoring + "/endpoints?sort=p95"), null, 200));
        assertThat(endpoints.get("endpoints")).hasSize(1);
        JsonNode endpoint = endpoints.get("endpoints").get(0);
        assertThat(endpoint.get("method").asText()).isEqualTo("GET");
        assertThat(endpoint.get("route").asText()).isEqualTo("/orders/{id}");
        assertThat(endpoint.get("avgMs").asDouble()).isEqualTo(120.0);

        JsonNode series = body(call(carol, get(monitoring + "/timeseries?method=GET&route={route}", "/orders/{id}"),
                null, 200));
        long seriesRequests = 0;
        for (JsonNode point : series.get("points")) {
            seriesRequests += point.get("requests").asLong();
        }
        assertThat(series.get("points").size()).as("last hour, minute steps").isBetween(60, 61);
        assertThat(seriesRequests).isEqualTo(2);

        JsonNode runtime = body(call(carol, get(monitoring + "/runtime"), null, 200));
        assertThat(runtime.get("available").asBoolean()).isTrue();
        boolean heapSeen = false;
        for (JsonNode point : runtime.get("points")) {
            heapSeen |= point.get("heapUsedBytes").asDouble() == 200.0;
        }
        assertThat(heapSeen).as("average of the two heap gauge samples").isTrue();

        JsonNode overview = body(call(carol, get("/api/v1/organizations/" + orgId + "/monitoring/overview"),
                null, 200));
        assertThat(overview.get("services").asInt()).isEqualTo(1);
        assertThat(overview.get("connectedServices").asInt()).isEqualTo(1);
        assertThat(overview.get("requests").asLong()).isEqualTo(2);

        assertThat(overview.get("database").get("calls").asLong()).isEqualTo(2);

        // 7. Database monitoring (Phase 10): exact percentiles over the derived DB calls.
        JsonNode db = body(call(carol, get(monitoring + "/database/summary"), null, 200));
        assertThat(db.get("calls").asLong()).as("one DB span per export (original + retry)").isEqualTo(2);
        assertThat(db.get("p95Ms").asDouble()).isEqualTo(100.0);
        assertThat(db.get("slowCalls").asLong()).as("default threshold 500 ms").isZero();
        assertThat(db.get("breakdown").get(0).get("dbSystem").asText()).isEqualTo("postgresql");
        assertThat(body(call(carol, get(monitoring + "/database/summary?slowMs=50"), null, 200))
                .get("slowCalls").asLong()).isEqualTo(2);

        JsonNode ops = body(call(carol, get(monitoring + "/database/operations?sort=p95"), null, 200));
        assertThat(ops.get("operations")).hasSize(1);
        JsonNode op = ops.get("operations").get(0);
        assertThat(op.get("operation").asText()).isEqualTo("SELECT * FROM orders WHERE id = ?");
        assertThat(op.get("table").asText()).isEqualTo("orders");
        assertThat(op.get("shareOfTime").asDouble()).isEqualTo(1.0);
        assertThat(op.get("slowestTraceId").asText()).isEqualTo(OtlpTestData.TRACE_ID);

        JsonNode calls = body(call(carol, get(monitoring + "/database/calls?minDurationMs=50"), null, 200));
        assertThat(calls.get("calls")).hasSize(2);
        assertThat(calls.get("calls").get(0).get("traceId").asText()).isEqualTo(OtlpTestData.TRACE_ID);
        JsonNode dbSeries = body(call(carol, get(monitoring + "/database/timeseries"), null, 200));
        long seriesCalls = 0;
        for (JsonNode point : dbSeries.get("points")) {
            seriesCalls += point.get("calls").asLong();
        }
        assertThat(seriesCalls).isEqualTo(2);
        assertThat(body(call(carol, get(monitoring + "/database/pool"), null, 200)).get("available").asBoolean())
                .as("the test export has no pool metrics").isFalse();
        call(carol, get(monitoring + "/database/operations?sort=fastest"), null, 400);

        // 8. Logs and traces explorer (Phase 11).
        String orgApi = "/api/v1/organizations/" + orgId;
        JsonNode tracePage = body(call(carol, get(orgApi + "/traces?serviceId=" + serviceId), null, 200));
        assertThat(tracePage.get("traces")).hasSize(1);
        JsonNode traceSummary = tracePage.get("traces").get(0);
        assertThat(traceSummary.get("traceId").asText()).isEqualTo(OtlpTestData.TRACE_ID);
        assertThat(traceSummary.get("rootName").asText()).isEqualTo("GET /orders/{id}");
        assertThat(traceSummary.get("entryName").asText()).as("first SERVER span").isEqualTo("GET /orders/{id}");
        assertThat(traceSummary.get("spans").asLong()).isEqualTo(2);
        assertThat(traceSummary.get("errorSpans").asLong()).isEqualTo(1);
        assertThat(body(call(carol, get(orgApi + "/traces?minDurationMs=500"), null, 200)).get("traces")).isEmpty();

        JsonNode trace = body(call(carol, get(orgApi + "/traces/" + OtlpTestData.TRACE_ID), null, 200));
        assertThat(trace.get("complete").asBoolean()).isTrue();
        assertThat(trace.get("spans").get(0).get("spanId").asText()).isEqualTo(OtlpTestData.SERVER_SPAN_ID);
        assertThat(trace.get("spans").get(1).get("depth").asInt()).isEqualTo(1);
        assertThat(trace.get("spans").get(1).get("offsetMs").asDouble()).isEqualTo(5.0);
        assertThat(trace.get("logs").size()).as("exception log(s) + the WARN log of the trace").isGreaterThanOrEqualTo(2);

        JsonNode warn = body(call(carol, get(orgApi + "/logs?minLevel=WARN&q=payment"), null, 200));
        assertThat(warn.get("logs")).hasSize(1);
        assertThat(warn.get("logs").get(0).get("message").asText()).isEqualTo("Payment retry for card [REDACTED]");
        assertThat(warn.get("logs").get(0).get("serviceName").asText()).isEqualTo("checkout");
        JsonNode page1 = body(call(carol, get(orgApi + "/logs?limit=1"), null, 200));
        assertThat(page1.get("nextCursor").isNull()).isFalse();
        JsonNode page2 = body(call(carol, get(orgApi + "/logs?limit=1&cursor=" + page1.get("nextCursor").asText()),
                null, 200));
        assertThat(page2.get("logs").get(0).get("id").asText()).isNotEqualTo(page1.get("logs").get(0).get("id").asText());
        JsonNode histogram = body(call(carol, get(orgApi + "/logs/histogram"), null, 200));
        long histogramTotal = 0;
        for (JsonNode b : histogram.get("buckets")) {
            histogramTotal += b.get("total").asLong();
        }
        assertThat(histogramTotal).isGreaterThanOrEqualTo(2);
        call(carol, get(orgApi + "/traces/not-a-trace"), null, 400);
        call(carol, get(orgApi + "/traces/" + "0".repeat(31) + "1"), null, 404);
        call(carol, get(orgApi + "/logs?cursor=garbage"), null, 400);

        // 9. Anomaly detection (Phase 12): discovery across tenants, series to the ML service,
        //    findings stored under the tenant, merged on repeat, dismissed by a user.
        AnomalyDetectionJob.Status run = detectionJob.runOnce(Instant.now().plusSeconds(120));
        assertThat(run.lastError()).isNull();
        assertThat(STUB_ML.lastSecret()).isEqualTo(StubMl.SECRET);
        assertThat(STUB_ML.seriesKeys()).contains(serviceId + "|response_latency|service",
                serviceId + "|error_rate|GET /orders/{id}", serviceId + "|db_duration|service");
        JsonNode anomaliesPage = body(call(carol, get(orgApi + "/anomalies?serviceId=" + serviceId), null, 200));
        assertThat(anomaliesPage.get("anomalies")).hasSize(1);
        JsonNode anomaly = anomaliesPage.get("anomalies").get(0);
        assertThat(anomaly.get("metric").asText()).isEqualTo("response_latency");
        assertThat(anomaly.get("scope").asText()).isEqualTo("service");
        assertThat(anomaly.get("severity").asText()).isEqualTo("high");
        assertThat(anomaly.get("reason").asText()).startsWith("p95 latency");
        assertThat(anomaly.get("evidence").get("detector").asText()).isEqualTo("stub");
        assertThat(run.incidentsCreated()).as("a high anomaly opens an incident").isGreaterThanOrEqualTo(1);
        detectionJob.runOnce(Instant.now().plusSeconds(120));
        JsonNode merged = body(call(carol, get(orgApi + "/anomalies/" + anomaly.get("id").asText()), null, 200));
        assertThat(merged.get("occurrences").asInt()).as("repeat finding merges").isEqualTo(2);

        // 10. Incident correlation (Phase 13): the finding opened one automatic incident; the
        //     repeat finding merged into the same anomaly and did not create another.
        JsonNode incidentsPage = body(call(carol, get(orgApi + "/incidents"), null, 200));
        assertThat(incidentsPage.get("incidents")).hasSize(1);
        JsonNode incident = incidentsPage.get("incidents").get(0);
        String incidentPath = orgApi + "/incidents/" + incident.get("id").asText();
        assertThat(incident.get("source").asText()).isEqualTo("automatic");
        assertThat(incident.get("status").asText()).isEqualTo("open");
        assertThat(incident.get("severity").asText()).isEqualTo("high");
        assertThat(incident.get("anomalyCount").asInt()).isEqualTo(1);
        assertThat(incident.get("title").asText()).isEqualTo("Latency increase on checkout");
        JsonNode incidentDetail = body(call(carol, get(incidentPath), null, 200));
        assertThat(incidentDetail.get("affectedServices").get(0).asText()).isEqualTo("checkout");
        assertThat(incidentDetail.get("anomalies").get(0).get("id").asText()).isEqualTo(anomaly.get("id").asText());
        assertThat(incidentDetail.get("timeline").get(0).get("type").asText()).isEqualTo("created");
        assertThat(incidentDetail.get("timeline").get(1).get("type").asText()).isEqualTo("anomaly_linked");
        assertThat(incidentDetail.get("evidence").get("from").isNull()).isFalse();

        // Phase 14: the detection job analysed the new incident; analysis can be re-run on request.
        JsonNode analysis = body(call(carol, get(incidentPath + "/analysis"), null, 200));
        assertThat(analysis.get("analyzedAt").isNull()).as("analysed by the detection job").isFalse();
        assertThat(analysis.get("hypotheses").size()).isGreaterThanOrEqualTo(1);
        assertThat(analysis.get("hypotheses").get(0).get("confidence").asDouble()).isLessThanOrEqualTo(0.9);
        assertThat(analysis.get("hypotheses").get(0).get("steps").size()).isGreaterThanOrEqualTo(1);
        assertThat(analysis.get("note").asText()).contains("None is confirmed");
        JsonNode rerun = body(call(carol, post(incidentPath + "/analysis"), null, 200));
        assertThat(rerun.get("period").get("from").isNull()).isFalse();
        assertThat(body(call(carol, get(incidentPath), null, 200)).get("timeline").toString()).contains("recommendation_added");
        assertThat(body(call(carol, get(orgApi + "/incidents?minSeverity=critical"), null, 200)).get("incidents"))
                .isEmpty();
        call(carol, get(orgApi + "/incidents?status=gone"), null, 400);

        JsonNode dismissed = body(call(carol, post(orgApi + "/anomalies/" + anomaly.get("id").asText() + "/dismiss"),
                null, 200));
        assertThat(dismissed.get("status").asText()).isEqualTo("dismissed");
        call(carol, post(orgApi + "/anomalies/" + anomaly.get("id").asText() + "/dismiss"), null, 409);
        assertThat(body(call(carol, get(orgApi + "/anomalies"), null, 200)).get("anomalies")).isEmpty();
        assertThat(body(call(carol, get(orgApi + "/anomalies?status=dismissed"), null, 200)).get("anomalies"))
                .hasSize(1);
        assertThat(body(call(carol, get(orgApi + "/anomalies/detection-status"), null, 200)).get("lastSuccessAt")
                .isNull()).isFalse();

        // With its only anomaly ended, the untouched automatic incident resolves itself.
        IncidentCorrelator.Result correlation = TenantContext.callInOrganization(org, () -> correlator.correlate(org));
        assertThat(correlation.incidentsRecovered()).isEqualTo(1);
        JsonNode recovered = body(call(carol, get(incidentPath), null, 200)).get("incident");
        assertThat(recovered.get("status").asText()).isEqualTo("resolved");
        assertThat(recovered.get("resolutionNotes").asText()).startsWith("Automatically resolved");
        assertThat(body(call(carol, get(orgApi + "/incidents"), null, 200)).get("incidents")).isEmpty();
        assertThat(body(call(carol, get(orgApi + "/incidents?status=resolved"), null, 200)).get("incidents"))
                .hasSize(1);

        // Manual incident: validation, lifecycle, assignment, comments and the timeline.
        String carolId = field(call(carol, get("/api/v1/users/me"), null, 200), "id");
        call(carol, post(orgApi + "/incidents"), "{\"projectId\":\"" + projectId
                + "\",\"title\":\"Checkout page blank\",\"severity\":\"sev1\"}", 400);
        call(carol, post(orgApi + "/incidents"), "{\"projectId\":\"" + UUID.randomUUID()
                + "\",\"title\":\"Checkout page blank\",\"severity\":\"high\"}", 404);
        JsonNode manual = body(call(carol, post(orgApi + "/incidents"), "{\"projectId\":\"" + projectId
                + "\",\"serviceId\":\"" + serviceId + "\",\"title\":\"Checkout page blank\",\"severity\":\"medium\"}",
                201)).get("incident");
        assertThat(manual.get("source").asText()).isEqualTo("manual");
        assertThat(manual.get("createdBy").asText()).isEqualTo(carolId);
        String manualPath = orgApi + "/incidents/" + manual.get("id").asText();
        call(carol, patch(manualPath), "{\"status\":\"closed\"}", 409);
        call(carol, patch(manualPath), "{\"assigneeId\":\"" + UUID.randomUUID() + "\"}", 400);
        JsonNode acked = body(call(carol, patch(manualPath), "{\"status\":\"acknowledged\",\"severity\":\"critical\","
                + "\"assigneeId\":\"" + carolId + "\"}", 200)).get("incident");
        assertThat(acked.get("status").asText()).isEqualTo("acknowledged");
        assertThat(acked.get("severity").asText()).isEqualTo("critical");
        assertThat(acked.get("acknowledgedAt").isNull()).isFalse();
        assertThat(acked.get("assigneeName").asText()).isEqualTo("IT User");
        JsonNode comment = body(call(carol, post(manualPath + "/comments"), "{\"body\":\"Rolled back the release\"}",
                201));
        assertThat(comment.get("authorName").asText()).isEqualTo("IT User");
        call(carol, delete(manualPath + "/comments/" + comment.get("id").asText()), null, 204);
        call(carol, delete(manualPath + "/comments/" + comment.get("id").asText()), null, 404);
        JsonNode done = body(call(carol, patch(manualPath),
                "{\"status\":\"resolved\",\"resolutionNotes\":\"Release rolled back\"}", 200));
        assertThat(done.get("incident").get("resolvedAt").isNull()).isFalse();
        assertThat(done.get("incident").get("resolutionNotes").asText()).isEqualTo("Release rolled back");
        assertThat(done.get("comments")).isEmpty();
        List<String> types = new ArrayList<>();
        done.get("timeline").forEach(e -> types.add(e.get("type").asText()));
        assertThat(types).containsExactly("created", "status_changed", "severity_changed", "assigned", "comment_added",
                "comment_deleted", "status_changed", "resolved_notes_set");
        assertThat(done.get("timeline").get(1).get("actorName").asText()).isEqualTo("IT User");
        assertThat(body(call(carol, patch(manualPath), "{\"status\":\"closed\"}", 200)).get("incident")
                .get("closedAt").isNull()).isFalse();
        call(carol, patch(manualPath), "{\"status\":\"open\"}", 409);

        // 11. Alerts (Phase 15): channel validation and masking, test delivery with a recorded
        //     failure, a rule that fires, is delivered (and fails to an unreachable host), then resolves.
        JsonNode channel = body(call(carol, post(orgApi + "/alerts/channels"), "{\"name\":\"Ops hook\",\"type\":\"webhook\","
                + "\"target\":\"https://pulseops-journey.invalid/hook/secret-token\"}", 201));
        String channelId = channel.get("id").asText();
        assertThat(channel.get("target").asText()).isEqualTo("https://pulseops-journey.invalid/…");
        call(carol, post(orgApi + "/alerts/channels"), "{\"name\":\"Plain\",\"type\":\"webhook\",\"target\":\"http://hooks.example.com/x\"}", 400);
        call(carol, post(orgApi + "/alerts/channels"), "{\"name\":\"ops hook\",\"type\":\"email\",\"target\":\"ops@example.com\"}", 409);
        JsonNode tested = body(call(carol, post(orgApi + "/alerts/channels/" + channelId + "/test"), null, 200));
        assertThat(tested.get("status").asText()).isEqualTo("failed");
        assertThat(tested.get("error").asText()).contains("Host not found");
        call(carol, post(orgApi + "/alerts/rules"), "{\"name\":\"Too many\",\"metric\":\"error_rate\",\"operator\":\"gt\","
                + "\"threshold\":150,\"severity\":\"high\"}", 400);
        String ruleBody = "{\"name\":\"Any traffic\",\"metric\":\"request_rate\",\"operator\":\"%s\",\"threshold\":%s,"
                + "\"windowSeconds\":300,\"severity\":\"medium\",\"minRequests\":0,\"serviceId\":\"" + serviceId
                + "\",\"channelIds\":[\"" + channelId + "\"]}";
        JsonNode rule = body(call(carol, post(orgApi + "/alerts/rules"), String.format(ruleBody, "gte", "0"), 201));
        String rulePath = orgApi + "/alerts/rules/" + rule.get("id").asText();
        assertThat(rule.get("projectId").asText()).isEqualTo(projectId);
        assertThat(rule.get("channels").get(0).get("name").asText()).isEqualTo("Ops hook");
        AlertEvaluator.Status evaluation = alertEvaluator.runOnce(Instant.now().plusSeconds(120));
        assertThat(evaluation.lastError()).isNull();
        assertThat(evaluation.alertsOpened()).isGreaterThanOrEqualTo(1);
        JsonNode firing = body(call(carol, get(orgApi + "/alerts/events?state=firing"), null, 200)).get("events");
        assertThat(firing).hasSize(1);
        assertThat(firing.get(0).get("serviceName").asText()).isEqualTo("checkout");
        assertThat(firing.get(0).get("notifications").get(0).get("status").asText()).isEqualTo("failed");
        assertThat(firing.get(0).get("notifications").get(0).get("attempts").asInt()).isEqualTo(1);
        assertThat(body(call(carol, get(rulePath), null, 200)).get("firing").asInt()).isEqualTo(1);
        alertEvaluator.runOnce(Instant.now().plusSeconds(120));
        assertThat(body(call(carol, get(orgApi + "/alerts/events?state=firing"), null, 200)).get("events"))
                .as("a firing alert is not opened twice").hasSize(1);
        call(carol, put(rulePath), String.format(ruleBody, "gt", "1000000"), 200);
        alertEvaluator.runOnce(Instant.now().plusSeconds(120));
        assertThat(body(call(carol, get(orgApi + "/alerts/events?state=firing"), null, 200)).get("events")).isEmpty();
        JsonNode resolvedAlerts = body(call(carol, get(orgApi + "/alerts/events?state=resolved"), null, 200)).get("events");
        assertThat(resolvedAlerts).hasSize(1);
        assertThat(resolvedAlerts.get(0).get("resolvedAt").isNull()).isFalse();
        assertThat(body(call(carol, get(orgApi + "/alerts/notifications"), null, 200)).size()).isGreaterThanOrEqualTo(3);
        call(carol, delete(rulePath), null, 204);
        call(carol, delete(orgApi + "/alerts/channels/" + channelId), null, 204);

        // 12. Analytics (Phase 16): organization traffic, endpoint ranking, incident statistics, reliability.
        JsonNode traffic = body(call(carol, get(orgApi + "/analytics/traffic"), null, 200));
        assertThat(traffic.get("points").size()).isGreaterThan(0);
        assertThat(body(call(carol, get(orgApi + "/analytics/endpoints?sort=p95"), null, 200)).get("sort").asText())
                .isEqualTo("p95");
        call(carol, get(orgApi + "/analytics/endpoints?sort=random"), null, 400);
        JsonNode incidentStats = body(call(carol, get(orgApi + "/analytics/incidents"), null, 200));
        assertThat(incidentStats.get("opened").asLong()).as("automatic and manual incidents").isGreaterThanOrEqualTo(2);
        assertThat(incidentStats.get("timeToResolve").get("count").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(incidentStats.get("series").size()).isGreaterThan(0);
        JsonNode reliability = body(call(carol, get(orgApi + "/analytics/reliability"), null, 200));
        assertThat(reliability.get("services").toString()).contains("checkout");

        // 13. Retention (Phase 17): periods per data type with usage, custom value, reset, cleanup run.
        JsonNode retention = body(call(carol, get(orgApi + "/retention?usage=true"), null, 200));
        assertThat(retention.size()).isEqualTo(10);
        assertThat(retention.toString()).contains("\"dataType\":\"application_logs\"")
                .contains("\"dataType\":\"error_issues\"").contains("\"dataType\":\"error_issue_counts\"");
        JsonNode changed = body(call(carol, put(orgApi + "/retention/application_logs"), "{\"retentionDays\":14}", 200));
        assertThat(changed.toString()).contains("\"retentionDays\":14,\"defaultDays\":7,\"custom\":true");
        call(carol, put(orgApi + "/retention/application_logs"), "{\"retentionDays\":0}", 400);
        call(carol, put(orgApi + "/retention/users"), "{\"retentionDays\":10}", 400);
        call(carol, delete(orgApi + "/retention/application_logs"), null, 200);
        RetentionService.Status cleanup = retentionService.runOnce(Instant.now());
        assertThat(cleanup.lastError()).isNull();
        assertThat(cleanup.organizations()).isGreaterThanOrEqualTo(1);
        assertThat(body(call(carol, get(orgApi + "/logs"), null, 200)).get("logs").size())
                .as("recent telemetry survives cleanup").isGreaterThan(0);

        // 14. Deployments (ADR-031): the agent's service.version was detected; a pipeline announces the next
        //     version with the integration key; a person records and deletes one.
        String deployments = orgApi + "/deployments?serviceId=" + serviceId;
        JsonNode detected = body(call(carol, get(deployments), null, 200)).get("deployments");
        assertThat(detected.toString()).contains("\"version\":\"1.4.2\"").contains("\"source\":\"detected\"")
                .contains("\"environment\":\"production\"");
        JsonNode announced = json.readTree(mvc.perform(post("/api/v1/ingest/v1/deployments")
                        .header("X-PulseOps-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"checkout\",\"version\":\"1.4.3\",\"commitSha\":\"A1B2C3D\","
                                + "\"description\":\"Faster checkout\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        assertThat(announced.get("previousVersion").asText()).isEqualTo("1.4.2");
        assertThat(announced.get("commitSha").asText()).isEqualTo("a1b2c3d");
        assertThat(announced.get("source").asText()).isEqualTo("api");
        mvc.perform(post("/api/v1/ingest/v1/deployments").header("X-PulseOps-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"service\":\"checkout\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/ingest/v1/deployments").header("X-PulseOps-Key", "po_" + "A".repeat(43))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"9\"}"))
                .andExpect(status().isUnauthorized());
        String manualId = field(call(carol, post(orgApi + "/services/" + serviceId + "/deployments"),
                "{\"version\":\"1.4.4\",\"description\":\"Hotfix\"}", 201), "id");
        call(carol, delete(orgApi + "/deployments/" + manualId), null, 204);
        JsonNode history = body(call(carol, get(deployments), null, 200)).get("deployments");
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).get("version").asText()).as("newest first").isEqualTo("1.4.3");

        // 15. Dependency map (ADR-033): the agent's PostgreSQL client span becomes a database dependency.
        JsonNode dependencies = body(call(carol, get(orgApi + "/dependencies"), null, 200));
        assertThat(dependencies.get("nodes").toString()).contains("\"type\":\"DATABASE\"").contains("checkout");
        assertThat(dependencies.get("edges").size()).isGreaterThan(0);
        assertThat(body(call(carol, get(orgApi + "/dependencies?serviceId=" + serviceId), null, 200))
                .get("edges").size()).isGreaterThan(0);
        call(carol, get(orgApi + "/dependencies?from=" + Instant.now().minus(10, ChronoUnit.DAYS) + "&to="
                + Instant.now()), null, 400);

        // 16. Replay (ADR-038): detection over the past half hour of stored telemetry, in the background.
        //     It finds what live detection found, analyses it, and changes nothing live.
        String replays = orgApi + "/replays";
        int liveIncidents = body(call(carol, get(orgApi + "/incidents?status=all"), null, 200)).get("incidents").size();
        int liveAlerts = body(call(carol, get(orgApi + "/alerts/events"), null, 200)).get("events").size();
        Instant replayTo = Instant.now();
        call(carol, post(replays), String.format("{\"from\":\"%s\",\"to\":\"%s\"}",
                replayTo.minus(5, ChronoUnit.MINUTES), replayTo), 400);                       // too short
        call(carol, post(replays), String.format("{\"from\":\"%s\",\"to\":\"%s\"}",
                replayTo.minus(10, ChronoUnit.DAYS), replayTo.minus(9, ChronoUnit.DAYS)), 400); // no data then
        call(carol, post(replays), String.format("{\"from\":\"%s\",\"to\":\"%s\",\"sensitivity\":\"extreme\"}",
                replayTo.minus(30, ChronoUnit.MINUTES), replayTo), 400);
        JsonNode queued = body(call(carol, post(replays), String.format(
                "{\"from\":\"%s\",\"to\":\"%s\",\"serviceId\":\"%s\",\"sensitivity\":\"high\"}",
                replayTo.minus(30, ChronoUnit.MINUTES), replayTo, serviceId), 202));
        String replayPath = replays + "/" + queued.get("id").asText();
        assertThat(queued.get("projectId").asText()).isEqualTo(projectId);
        JsonNode replay = null;
        for (int i = 0; i < 100; i++) {
            replay = body(call(carol, get(replayPath), null, 200));
            String state = replay.at("/replay/status").asText();
            if (!state.equals("queued") && !state.equals("running")) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(replay.at("/replay/status").asText()).as(replay.toString()).isEqualTo("done");
        assertThat(replay.at("/replay/progress").asDouble()).isEqualTo(1.0);
        assertThat(replay.at("/replay/summary/services").asInt()).isEqualTo(1);
        assertThat(replay.at("/replay/summary/minutes").asInt()).isBetween(28, 30);
        assertThat(replay.at("/replay/summary/anomaliesFound").asInt()).isEqualTo(1);
        assertThat(replay.at("/replay/summary/incidentsFound").asInt()).isEqualTo(1);
        JsonNode replayed = replay.get("incidents").get(0);
        assertThat(replayed.get("title").asText()).isEqualTo("Latency increase on checkout");
        assertThat(replayed.get("severity").asText()).isEqualTo("high");
        assertThat(replayed.get("services").get(0).asText()).isEqualTo("checkout");
        assertThat(replayed.get("hypotheses").size()).isGreaterThanOrEqualTo(1);
        assertThat(replayed.get("period").get("from").isNull()).isFalse();
        JsonNode replayedAnomaly = replayed.get("anomalies").get(0);
        assertThat(replayedAnomaly.get("metric").asText()).isEqualTo("response_latency");
        Instant replayedAt = Instant.parse(replayedAnomaly.get("detectedAt").asText());
        assertThat(replayedAt).as("detected at a replayed minute, not now")
                .isEqualTo(replayedAt.truncatedTo(ChronoUnit.MINUTES))
                .isBeforeOrEqualTo(Instant.parse(replay.at("/replay/to").asText()));
        assertThat(replayedAnomaly.get("occurrences").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(replay.get("otherAnomalies")).isEmpty();
        assertThat(replay.get("note").asText()).contains("Nobody was notified");
        assertThat(body(call(carol, get(orgApi + "/incidents?status=all"), null, 200)).get("incidents").size())
                .as("replay never opens live incidents").isEqualTo(liveIncidents);
        assertThat(body(call(carol, get(orgApi + "/alerts/events"), null, 200)).get("events").size())
                .as("replay never fires alerts").isEqualTo(liveAlerts);
        JsonNode replayList = body(call(carol, get(replays), null, 200));
        assertThat(replayList.get("replays").get(0).get("id").asText()).isEqualTo(queued.get("id").asText());
        assertThat(replayList.at("/limits/maxHours").asInt()).isEqualTo(72);
        call(carol, delete(replayPath), null, 204);
        call(carol, get(replayPath), null, 404);

        call(carol, get(monitoring + "/summary?from=not-a-time"), null, 400);
        Session mallory = registerAndLogin("mallory-" + suffix + "@it.test");
        call(mallory, get(monitoring + "/summary"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/traces/" + OtlpTestData.TRACE_ID), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/anomalies"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/incidents"), null, 404);
        call(mallory, get(incidentPath), null, 404);
        call(mallory, get(incidentPath + "/analysis"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/alerts/rules"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/alerts/events"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/analytics/incidents"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/retention"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/deployments"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/dependencies"), null, 404);
        call(mallory, get("/api/v1/organizations/" + orgId + "/replays"), null, 404);
        call(mallory, post("/api/v1/organizations/" + orgId + "/replays"), String.format(
                "{\"from\":\"%s\",\"to\":\"%s\"}", replayTo.minus(30, ChronoUnit.MINUTES), replayTo), 404);
        call(mallory, post("/api/v1/organizations/" + orgId + "/services/" + serviceId + "/deployments"),
                "{\"version\":\"evil\"}", 404);
    }

    @Test
    void refreshTokensRotateAndReuseRevokesTheSession() throws Exception {
        Session bob = registerAndLogin("bob-" + UUID.randomUUID().toString().substring(0, 8) + "@it.test");

        MvcResult rotated = mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pulseops_refresh", bob.refreshToken()))
                        .header("X-PulseOps-Client", "web"))
                .andExpect(status().isOk())
                .andReturn();
        String newRefresh = refreshCookie(rotated);
        assertThat(newRefresh).isNotEqualTo(bob.refreshToken());

        // Replaying the old (rotated) token = theft signal → every session revoked.
        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pulseops_refresh", bob.refreshToken()))
                        .header("X-PulseOps-Client", "web"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("pulseops_refresh", newRefresh))
                        .header("X-PulseOps-Client", "web"))
                .andExpect(status().isUnauthorized());

        // Missing CSRF header is refused even with a valid-looking cookie.
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("pulseops_refresh", newRefresh)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_CHECK_FAILED"));
    }

    @Test
    void protectedEndpointsRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v1/organizations")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env")).andExpect(status().is4xxClientError());
    }

    // ------------------------------------------------------------------ helpers

    private record Session(String accessToken, String refreshToken) {
    }

    private Session registerAndLogin(String email) throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"fullName\":\"IT User\"}"))
                .andExpect(status().isCreated());
        MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();
        return new Session(body(login).get("accessToken").asText(), refreshCookie(login));
    }

    private MvcResult call(Session session, MockHttpServletRequestBuilder request, String jsonBody,
                           int expectedStatus) throws Exception {
        request.header("Authorization", "Bearer " + session.accessToken());
        if (jsonBody != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(jsonBody);
        }
        return mvc.perform(request).andExpect(status().is(expectedStatus)).andReturn();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String field(MvcResult result, String name) throws Exception {
        return body(result).get(name).asText();
    }

    private static String refreshCookie(MvcResult result) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            Matcher m = REFRESH_COOKIE.matcher(header);
            if (m.find() && !m.group(1).isEmpty()) {
                return m.group(1);
            }
        }
        throw new AssertionError("No refresh cookie in response");
    }
}
