package com.pulseops.processing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.deployment.service.DeploymentService;
import com.pulseops.errors.service.ErrorIssueService;
import com.pulseops.integration.domain.IntegrationType;
import com.pulseops.integration.service.TelemetryReceptionRecorder;
import com.pulseops.processing.model.EventType;
import com.pulseops.processing.model.IngestBatch;
import com.pulseops.processing.model.ServiceRelease;
import com.pulseops.processing.model.TelemetryEvent;
import com.pulseops.processing.store.TelemetryStore;
import com.pulseops.testsupport.TestProperties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class TelemetryProcessorTest {

    private final TelemetryStore store = mock(TelemetryStore.class);
    private final TelemetryReceptionRecorder reception = mock(TelemetryReceptionRecorder.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final DeploymentService deployments = mock(DeploymentService.class);
    private final ErrorIssueService errorIssues = mock(ErrorIssueService.class);
    private final TelemetryProcessor processor = new TelemetryProcessor(TestProperties.defaults(), store, reception, tx,
            deployments, errorIssues);

    private final UUID orgId = UUID.randomUUID();
    private final UUID serviceId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-21T12:00:00Z");

    @BeforeEach
    @SuppressWarnings("unchecked")
    void runTransactionsInline() {
        doAnswer(inv -> {
            assertThat(TenantContext.organizationId()).as("tenant bound before the transaction").isEqualTo(orgId);
            ((Consumer<TransactionStatus>) inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
    }

    @Test
    void storesEventsMetricsAndErrorLogsThenMarksConnected() {
        IngestBatch batch = batch(List.of(
                new TelemetryEvent(EventType.PERFORMANCE, "GET /a", now, Map.of(),
                        new TelemetryEvent.Http("GET", "/a", 200, 12), null, null, null, null),
                new TelemetryEvent(EventType.ERROR, "Boom", now, Map.of(), null, null,
                        new TelemetryEvent.Failure("X", "boom", null), null, null)));

        processor.process(batch);

        InOrder order = inOrder(store, reception);
        order.verify(store).saveEvents(batch);
        order.verify(store).mergeApiMetrics(eq(batch), argThat(aggs -> aggs.size() == 1));
        order.verify(store).saveErrorLogs(eq(batch), argThat(errors -> errors.size() == 1));
        order.verify(reception).recordReceived(orgId, serviceId, IntegrationType.REST_API, now);
        assertThat(processor.stats().processed()).isEqualTo(1);
        assertThat(TenantContext.organizationId()).as("context cleared afterwards").isNull();
    }

    @Test
    void storageFailureIsCountedAndDoesNotMarkConnected() {
        doThrow(new IllegalStateException("db down")).when(store).saveEvents(any());

        processor.process(batch(List.of(new TelemetryEvent(EventType.CUSTOM, "x", now, Map.of(), null, null, null,
                null, null))));

        assertThat(processor.stats().failed()).isEqualTo(1);
        verify(reception, never()).recordReceived(any(), any(), any(), any());
        verify(store, never()).saveErrorLogs(any(), anyList());
        assertThat(TenantContext.organizationId()).isNull();
    }

    @Test
    void otlpBatchesStoreSpansLogsDbOperationsAndMetricsAndAggregateDerivedRequests() {
        TelemetryEvent derived = new TelemetryEvent(EventType.PERFORMANCE, "GET /orders/{id}", now, Map.of(),
                new TelemetryEvent.Http("GET", "/orders/{id}", 500, 120), null, null, null, null);
        IngestBatch batch = new IngestBatch(UUID.randomUUID(), orgId, UUID.randomUUID(), serviceId,
                UUID.randomUUID(), IntegrationType.JAVA_AGENT, now, List.of(), List.of(derived),
                List.of(), List.of(), List.of(), List.of());

        processor.process(batch);

        InOrder order = inOrder(store, reception);
        order.verify(store).mergeApiMetrics(eq(batch), argThat(aggs -> aggs.size() == 1));
        order.verify(store).saveErrorLogs(eq(batch), argThat(errors -> errors.isEmpty()));
        order.verify(store).saveSpans(batch);
        order.verify(store).saveLogs(batch);
        order.verify(store).saveDbOperations(batch);
        order.verify(store).mergeMetricPoints(batch);
        order.verify(reception).recordReceived(orgId, serviceId, IntegrationType.JAVA_AGENT, now);
        assertThat(processor.stats().processed()).isEqualTo(1);
    }

    @Test
    void versionedBatchesAreReportedToDeploymentTracking() {
        ServiceRelease release = new ServiceRelease("1.4.2", "production", null);
        UUID projectId = UUID.randomUUID();
        IngestBatch batch = new IngestBatch(UUID.randomUUID(), orgId, projectId, serviceId, UUID.randomUUID(),
                IntegrationType.JAVA_AGENT, now, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                release);

        processor.process(batch);

        verify(deployments).observe(orgId, projectId, serviceId, release, now);
    }

    @Test
    void aVersionTrackingFailureDoesNotCostTheBatch() {
        doThrow(new IllegalStateException("deployments table locked")).when(deployments)
                .observe(any(), any(), any(), any(), any());
        IngestBatch batch = new IngestBatch(UUID.randomUUID(), orgId, UUID.randomUUID(), serviceId, UUID.randomUUID(),
                IntegrationType.JAVA_AGENT, now, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                new ServiceRelease("2.0.0", null, null));

        processor.process(batch);

        verify(store).saveSpans(batch);
        verify(reception).recordReceived(orgId, serviceId, IntegrationType.JAVA_AGENT, now);
        assertThat(processor.stats().processed()).isEqualTo(1);
        assertThat(processor.stats().failed()).isEqualTo(0);
    }

    @Test
    void errorsAreCountedAsIssuesAfterStorageAndAFailureThereCostsNothing() {
        TelemetryEvent error = new TelemetryEvent(EventType.ERROR, "Boom", now, Map.of(), null, null,
                new TelemetryEvent.Failure("X", "boom", null), null, null);
        IngestBatch batch = batch(List.of(error));
        doThrow(new IllegalStateException("issues table locked")).when(errorIssues).record(any(), anyList());

        processor.process(batch);

        verify(errorIssues).record(eq(batch), argThat(errors -> errors.size() == 1));
        verify(reception).recordReceived(orgId, serviceId, IntegrationType.REST_API, now);
        assertThat(processor.stats().processed()).isEqualTo(1);
        assertThat(processor.stats().failed()).isEqualTo(0);
    }

    @Test
    void batchesWithoutErrorsDoNotTouchIssues() {
        processor.process(batch(List.of(new TelemetryEvent(EventType.CUSTOM, "x", now, Map.of(), null, null, null,
                null, null))));

        verify(errorIssues, never()).record(any(), anyList());
    }

    @Test
    void batchesWithoutAVersionDoNotTouchDeployments() {
        processor.process(batch(List.of()));

        verify(deployments, never()).observe(any(), any(), any(), any(), any());
    }

    @Test
    void submitIsRefusedUntilStarted() {
        assertThat(processor.submit(batch(List.of()))).isFalse();
    }

    private IngestBatch batch(List<TelemetryEvent> events) {
        return new IngestBatch(UUID.randomUUID(), orgId, UUID.randomUUID(), serviceId, UUID.randomUUID(),
                IntegrationType.REST_API, now, events);
    }
}
