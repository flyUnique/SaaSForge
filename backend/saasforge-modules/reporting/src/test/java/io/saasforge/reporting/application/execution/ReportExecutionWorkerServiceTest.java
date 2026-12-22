package io.saasforge.reporting.application.execution;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.event.model.EventContext;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportParameterProtector;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingNotificationEvent;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDatasetOrder;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSortDirection;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportComputationResult;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportExpressionEvaluator;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import io.saasforge.reporting.domain.plan.ReportPlanNode;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.slf4j.LoggerFactory;

@ExtendWith(MockitoExtension.class)
class ReportExecutionWorkerServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Mock private ReportDefinitionRepository definitions;
    @Mock private ReportVersionRepository versions;
    @Mock private ReportVersionDependencyRepository dependencies;
    @Mock private ReportExecutionRepository executions;
    @Mock private ReportResultSnapshotRepository snapshots;
    @Mock private ReportExecutionContextPort executionContexts;
    @Mock private ReportPlanCache planCache;
    @Mock private ReportBiReadPort biReadPort;
    @Mock private ReportPlanExecutor executor;
    @Mock private ReportSnapshotStore snapshotStore;
    @Mock private TransactionOperations transactions;
    @Mock private ReportingMetrics metrics;

    private final ReportSecurityDigests digests = new ReportSecurityDigests(new ReportCanonicalJson());
    private ReportExecutionWorkerService worker;

    @BeforeEach
    void setUp() {
        lenient().doAnswer(invocation -> invocation
                        .<org.springframework.transaction.support.TransactionCallback<?>>getArgument(0)
                        .doInTransaction(mock(TransactionStatus.class)))
                .when(transactions).execute(any());
        worker = workerWith(executor, transactions);
    }

    @Test
    void workerRejectsChangedCurrentDataScopeBeforeReadingDatasets() {
        SecurityContext submitted = context(Set.of(100L));
        ReportExecution queued = queued(submitted);
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(queued));
        when(executionContexts.reload(17L, 10L, 1L, "platform"))
                .thenReturn(context(Set.of(101L)));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_SECURITY_CONTEXT_CHANGED");
        verifyNoInteractions(biReadPort, executor, snapshots);
    }

    @Test
    void terminalExecutionFailurePublishesTraceAndFallbackContext() {
        ReportExecution running = queued(context(Set.of(100L))).start(600L, NOW.minusSeconds(20));
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(running));
        worker = workerWith(notifications);

        worker.failTerminal(1L, 10L, 500L, 600L,
                "REPORT_BI_TIMEOUT", "REPORT_BI_TIMEOUT", "trace-terminal", "platform");

        verify(executions).transition(eq(running), org.mockito.ArgumentMatchers.argThat(next ->
                next.status() == ReportExecutionStatus.FAILED
                        && "REPORT_BI_TIMEOUT".equals(next.errorCode())));
        assertThat(notifications.events).hasSize(1);
        assertThat(notifications.events.getFirst().eventType()).isEqualTo("report.execution.failed");
        assertThat(notifications.contexts.getFirst().values())
                .containsEntry("executionScope", "APP")
                .containsEntry("tenantId", "10")
                .containsEntry("sourceAppId", "1")
                .containsEntry("sourceAppCode", "platform")
                .containsEntry("principalType", "SYS_USER")
                .containsEntry("principalId", "17")
                .containsEntry("traceId", "trace-terminal");
        assertThat(notifications.events.getFirst().payload())
                .containsEntry("executionId", 500L)
                .containsEntry("errorCode", "REPORT_BI_TIMEOUT")
                .containsEntry("traceId", "trace-terminal")
                .doesNotContainKeys("parameters", "rows", "fileCode", "fileUrl", "sql", "token");
    }

    @Test
    void successfulExecutionPublishesFullContextAndLowSensitivePayload() {
        SecurityContext submitted = context(Set.of(100L));
        CompiledReportPlan plan = plan(List.of());
        AtomicReference<ReportExecution> persisted =
                new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        ReportComputationResult computation = new ReportComputationResult(
                Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW);
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        mockExecutableDefinition(submitted, plan, persisted, ReportVersionStatus.PUBLISHED);
        when(executor.execute(any(), any(), any(), any(), any(), any())).thenReturn(computation);
        when(snapshotStore.store(any(), any(), any())).thenAnswer(invocation -> {
            io.saasforge.reporting.domain.execution.ReportSnapshotPayload snapshotPayload =
                    invocation.getArgument(0);
            byte[] encoded = new ReportCanonicalJson().write(snapshotPayload)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return new ReportSnapshotStore.StoredPayload(
                    io.saasforge.reporting.domain.execution.ReportSnapshotStorageType.INLINE,
                    snapshotPayload, List.of(), encoded, "test-digest", encoded.length);
        });
        worker = workerWith(notifications);

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.succeeded()).isTrue();
        assertThat(notifications.events).hasSize(1);
        assertThat(notifications.events.getFirst().eventType()).isEqualTo("report.execution.succeeded");
        assertThat(notifications.contexts.getFirst().values())
                .containsEntry("executionScope", "APP")
                .containsEntry("tenantId", "10")
                .containsEntry("sourceAppId", "1")
                .containsEntry("sourceAppCode", "platform")
                .containsEntry("sourceAppName", "Platform Console")
                .containsEntry("sourceAppVersion", "1")
                .containsEntry("principalType", "SYS_USER")
                .containsEntry("principalId", "17")
                .containsEntry("principalName", "User 17")
                .containsEntry("traceId", "worker-trace");
        assertThat(notifications.events.getFirst().payload())
                .containsEntry("reportDefinitionId", 100L)
                .containsEntry("reportVersionId", 200L)
                .containsEntry("executionId", 500L)
                .containsEntry("snapshotId", 900L)
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("createdBy", 17L)
                .containsEntry("executionPrincipalId", 17L)
                .containsEntry("traceId", "worker-trace")
                .doesNotContainKeys("parameters", "rows", "fileCode", "fileUrl", "sql", "token");
    }

    @Test
    void successfulRetryReturnsTheExistingSnapshot() {
        SecurityContext submitted = context(Set.of(100L));
        ReportExecution succeeded = queued(submitted).start(600L, NOW.minusSeconds(20))
                .succeed(NOW.minusSeconds(10)).attachSnapshot(700L);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(700L);
        when(snapshot.payloadDigest()).thenReturn("payload-digest");
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(succeeded));
        when(snapshots.findByExecution(1L, 10L, 500L)).thenReturn(Optional.of(snapshot));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.snapshotId()).isEqualTo(700L);
        verifyNoInteractions(executor, executionContexts, biReadPort);
    }

    @Test
    void successfulRetryUsesSnapshotLookupWhenConcurrentJoinMissesSnapshotId() {
        SecurityContext submitted = context(Set.of(100L));
        ReportExecution succeeded = queued(submitted).start(600L, NOW.minusSeconds(20))
                .succeed(NOW.minusSeconds(10));
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(snapshot.id()).thenReturn(700L);
        when(snapshot.payloadDigest()).thenReturn("payload-digest");
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(succeeded));
        when(snapshots.findByExecution(1L, 10L, 500L)).thenReturn(Optional.of(snapshot));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.snapshotId()).isEqualTo(700L);
        verifyNoInteractions(executor, executionContexts, biReadPort);
    }

    @Test
    void executionMissingBeforeTheSubmissionTransactionIsVisibleIsRetryable() {
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.empty());

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_EXECUTION_NOT_READY");
        assertThat(result.retryable()).isTrue();
        verifyNoInteractions(executionContexts, biReadPort, executor, snapshots);
    }

    @Test
    void mismatchedAsyncJobIdIsRejectedBeforeIamReload() {
        ReportExecution queued = queued(context(Set.of(100L)));
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(queued));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 601L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
        verifyNoInteractions(executionContexts, biReadPort, executor, snapshots);
    }

    @Test
    void executionInAnotherScopeIsIndistinguishableFromMissing() {
        when(executions.findByIdForUpdate(2L, 11L, 500L)).thenReturn(Optional.empty());

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(2L, 11L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_EXECUTION_NOT_READY");
        assertThat(result.retryable()).isTrue();
        verifyNoInteractions(executionContexts, biReadPort, executor, snapshots);
    }

    @Test
    void revokedRunPermissionIsPermanent() {
        SecurityContext submitted = context(Set.of(100L));
        when(executions.findByIdForUpdate(1L, 10L, 500L))
                .thenReturn(Optional.of(queued(submitted)));
        when(executionContexts.reload(17L, 10L, 1L, "platform"))
                .thenReturn(context(Set.of(100L), Set.of()));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_FORBIDDEN");
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(biReadPort, executor, snapshots);
    }

    @Test
    void parameterDigestMismatchStopsBeforeDefinitionResolution() {
        SecurityContext submitted = context(Set.of(100L));
        ReportExecution queued = ReportExecution.queue(500L, 1L, 10L, 100L, 200L, 17L, 17L,
                600L, "same-key", ReportTriggerType.API,
                new ReportParameterEnvelope(Map.of("year", ReportScalar.number("2026"))),
                digests.parameters(Map.of()), digests.dataScope(submitted), digests.securityContext(submitted),
                "plan-digest", NOW.minusSeconds(30), 900L);
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(queued));
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_PARAMETER_DIGEST_MISMATCH");
        verifyNoInteractions(definitions, versions, biReadPort, executor, snapshots);
        verify(metrics).execution(ReportExecutionStatus.FAILED, ReportTriggerType.API);
        verify(metrics).executionDuration(org.mockito.ArgumentMatchers.eq(ReportExecutionStatus.FAILED),
                org.mockito.ArgumentMatchers.eq(ReportTriggerType.API),
                org.mockito.ArgumentMatchers.any(Duration.class));
    }

    @Test
    void disabledDefinitionStopsBeforeLoadingTheVersion() {
        SecurityContext submitted = context(Set.of(100L));
        io.saasforge.reporting.domain.definition.ReportDefinition definition =
                mock(io.saasforge.reporting.domain.definition.ReportDefinition.class);
        when(executions.findByIdForUpdate(1L, 10L, 500L))
                .thenReturn(Optional.of(queued(submitted)));
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);
        when(definitions.findById(1L, 100L)).thenReturn(Optional.of(definition));
        when(definition.enabled()).thenReturn(false);

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_DEFINITION_DISABLED");
        verifyNoInteractions(versions, biReadPort, executor, snapshots);
    }

    @Test
    void cancelledExecutionDoesNotReloadIamOrRunAgain() {
        ReportExecution cancelled = queued(context(Set.of(100L))).cancel(NOW.minusSeconds(20));
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(cancelled));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_EXECUTION_CANCELLED");
        verifyNoInteractions(executionContexts, biReadPort, executor, snapshots);
    }

    @Test
    void archivedVersionAlreadyPinnedByAQueuedExecutionCanComplete() {
        SecurityContext submitted = context(Set.of(100L));
        ReportDependency dependency = new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                "sales", 301L, "4", "expected-digest");
        CompiledReportPlan plan = plan(List.of(dependency));
        AtomicReference<ReportExecution> persisted =
                new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        io.saasforge.reporting.domain.definition.ReportDefinition definition =
                mock(io.saasforge.reporting.domain.definition.ReportDefinition.class);
        io.saasforge.reporting.domain.definition.ReportVersion version =
                mock(io.saasforge.reporting.domain.definition.ReportVersion.class);
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        ReportComputationResult computation = new ReportComputationResult(
                Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW);

        when(executions.findByIdForUpdate(1L, 10L, 500L))
                .thenAnswer(invocation -> Optional.of(persisted.get()));
        doAnswer(invocation -> {
            persisted.set(invocation.getArgument(1));
            return null;
        }).when(executions).transition(any(), any());
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);
        when(definitions.findById(1L, 100L)).thenReturn(Optional.of(definition));
        when(definition.id()).thenReturn(100L);
        when(definition.appId()).thenReturn(1L);
        when(definition.enabled()).thenReturn(true);
        when(versions.findById(1L, 200L)).thenReturn(Optional.of(version));
        when(version.id()).thenReturn(200L);
        when(version.appId()).thenReturn(1L);
        when(version.reportDefinitionId()).thenReturn(100L);
        when(version.status()).thenReturn(ReportVersionStatus.ARCHIVED);
        when(version.currentDefinitionContentDigest()).thenReturn("a".repeat(64));
        when(version.payload()).thenReturn(payload);
        when(payload.zoneId()).thenReturn(ZoneId.of("Asia/Hong_Kong"));
        when(payload.locale()).thenReturn(Locale.ENGLISH);
        when(planCache.get(new ReportPlanCacheKey(1L, 200L, plan.compiledPlanDigest()))).thenReturn(Optional.of(plan));
        when(dependencies.findByVersion(1L, 200L)).thenReturn(List.of(dependency));
        when(biReadPort.verifyDatasetVersionForExecution(submitted, 301L))
                .thenReturn(new ReportDatasetContract(30L, "sales", "Sales", 301L,
                        4, "expected-digest", 10_000, List.of(), List.of(
                        new ReportDatasetFieldContract("id", ReportValueType.NUMBER))));
        when(executor.execute(any(), any(), any(), any(), any(), any())).thenReturn(computation);
        when(snapshotStore.store(any(), any(), any())).thenAnswer(invocation -> {
            io.saasforge.reporting.domain.execution.ReportSnapshotPayload snapshotPayload =
                    invocation.getArgument(0);
            byte[] encoded = new ReportCanonicalJson().write(snapshotPayload)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return new ReportSnapshotStore.StoredPayload(
                    io.saasforge.reporting.domain.execution.ReportSnapshotStorageType.INLINE,
                    snapshotPayload, List.of(), encoded, "test-digest", encoded.length);
        });

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.succeeded()).isTrue();
        assertThat(result.snapshotId()).isEqualTo(900L);
        assertThat(persisted.get().status())
                .isEqualTo(io.saasforge.reporting.domain.execution.ReportExecutionStatus.SUCCEEDED);
        assertThat(persisted.get().snapshotId()).isEqualTo(900L);
        verify(metrics).queueWait(ReportTriggerType.API, Duration.ofSeconds(30));
        verify(metrics).execution(ReportExecutionStatus.RUNNING, ReportTriggerType.API);
        verify(metrics).execution(ReportExecutionStatus.SUCCEEDED, ReportTriggerType.API);
        verify(metrics).snapshotBytes(org.mockito.ArgumentMatchers.longThat(value -> value > 0));
        verify(metrics).stageDuration(eq(ReportingMetrics.Stage.SNAPSHOT_WRITE), any(Duration.class));
        verify(metrics).resources(eq(ReportingMetrics.Resource.SNAPSHOT_FILES),
                org.mockito.ArgumentMatchers.anyLong());
        verify(metrics).repeatRows(0);
        verify(biReadPort).verifyDatasetVersionForExecution(submitted, 301L);
    }

    @Test
    void routeBindingCannotAuthorizeADifferentExecutionVersionBeforeThePlanCache() {
        SecurityContext submitted = context(Set.of(100L));
        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(queued(submitted)));
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);
        var routes = io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L);
        var binding = io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(submitted,
                ReportExecutionApplicationService.identity(submitted, "sales"), 900L,
                io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference.nativeVersion("201"),
                "a".repeat(64), 1L, "wrong-version", "b".repeat(64));
        when(routes.binding(submitted, 900L)).thenReturn(binding);
        worker = new ReportExecutionWorkerService(
                definitions, versions, dependencies, executions, snapshots, executionContexts,
                ReportParameterProtector.identity(), planCache, biReadPort,
                new ReportFunctionRegistry(List.of()), executor, snapshotStore,
                new ReportCanonicalJson(), new ReportDigestService(), digests, new ReportingProperties(),
        metrics, ReportNotificationPort.noop(), transactions, Clock.fixed(NOW, ZoneOffset.UTC),
                () -> 900L, () -> routes, new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                        List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));

        var result = worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_ROUTE_BINDING_MISMATCH");
        verifyNoInteractions(versions, planCache, biReadPort, executor, snapshots);
        verify(routes, org.mockito.Mockito.never()).verify(any(), any());
    }

    @Test
    void installedDependenciesUseTheSavedInstallationAndPreserveTheRunBinding() {
        SecurityContext submitted = context(Set.of(100L));
        ReportDependency dependency = new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                "sales", 301L, "4", "expected-digest");
        ReportDependency metricDependency = new ReportDependency(ReportDependencyType.BI_METRIC_VERSION,
                "total", 401L, "2", "metric-digest");
        CompiledReportPlan plan = plan(List.of(dependency, metricDependency));
        AtomicReference<ReportExecution> persisted =
                new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        io.saasforge.reporting.domain.definition.ReportDefinition definition =
                mock(io.saasforge.reporting.domain.definition.ReportDefinition.class);
        io.saasforge.reporting.domain.definition.ReportVersion version =
                mock(io.saasforge.reporting.domain.definition.ReportVersion.class);
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        ReportComputationResult computation = new ReportComputationResult(
                Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW);

        when(executions.findByIdForUpdate(1L, 10L, 500L))
                .thenAnswer(invocation -> Optional.of(persisted.get()));
        doAnswer(invocation -> {
            persisted.set(invocation.getArgument(1));
            return null;
        }).when(executions).transition(any(), any());
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);
        when(definitions.findById(1L, 100L)).thenReturn(Optional.of(definition));
        when(definition.id()).thenReturn(100L);
        when(definition.appId()).thenReturn(1L);
        when(definition.enabled()).thenReturn(false);
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        when(version.id()).thenReturn(200L);
        when(version.appId()).thenReturn(1L);
        when(version.reportDefinitionId()).thenReturn(100L);
        when(version.status()).thenReturn(ReportVersionStatus.SEALED);
        when(version.payload()).thenReturn(payload);
        when(payload.zoneId()).thenReturn(ZoneId.of("Asia/Hong_Kong"));
        when(payload.locale()).thenReturn(Locale.ENGLISH);
        when(planCache.get(new ReportPlanCacheKey(1L, 200L, plan.compiledPlanDigest()))).thenReturn(Optional.of(plan));
        when(dependencies.findByVersion(1L, 200L)).thenReturn(List.of(dependency, metricDependency));
        when(biReadPort.verifyDatasetVersionForInstallation(submitted, 802L, 301L, false))
                .thenReturn(new ReportDatasetContract(30L, "sales", "Sales", 301L,
                        4, "expected-digest", 10_000, List.of(), List.of(
                        new ReportDatasetFieldContract("id", ReportValueType.NUMBER))));
        var metric = mock(io.saasforge.reporting.application.port.ReportMetricContract.class);
        when(metric.contentDigest()).thenReturn("metric-digest");
        when(metric.revisionNo()).thenReturn(2);
        when(biReadPort.verifyMetricVersionForInstallation(submitted, 802L, 401L, false)).thenReturn(metric);
        when(executor.execute(any(), any(), any(), any(), any(), any())).thenReturn(computation);
        when(snapshotStore.store(any(), any(), any())).thenAnswer(invocation -> {
            io.saasforge.reporting.domain.execution.ReportSnapshotPayload snapshotPayload =
                    invocation.getArgument(0);
            byte[] encoded = new ReportCanonicalJson().write(snapshotPayload)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return new ReportSnapshotStore.StoredPayload(
                    io.saasforge.reporting.domain.execution.ReportSnapshotStorageType.INLINE,
                    snapshotPayload, List.of(), encoded, "test-digest", encoded.length);
        });

        var routes = io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L);
        var binding = io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(submitted,
                ReportExecutionApplicationService.identity(submitted, "sales"), 900L,
                io.saasforge.reporting.testsupport.ReportRouteTestFixture.prepared(1L, 200L, 802L),
                "a".repeat(64), 1L, "installed-request", "b".repeat(64));
        when(routes.binding(submitted, 900L)).thenReturn(binding);
        lenient().when(version.installedDigest()).thenReturn(binding.decision().version().digest());
        worker = new ReportExecutionWorkerService(
                definitions, versions, dependencies, executions, snapshots, executionContexts,
                ReportParameterProtector.identity(), planCache, biReadPort,
                new ReportFunctionRegistry(List.of()), executor, snapshotStore,
                new ReportCanonicalJson(), new ReportDigestService(), digests, new ReportingProperties(),
        metrics, ReportNotificationPort.noop(), transactions, Clock.fixed(NOW, ZoneOffset.UTC),
                () -> 900L, () -> routes, new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                        List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.succeeded()).as(result.errorCode()).isTrue();
        var run = org.mockito.ArgumentCaptor.forClass(ReportRunContext.class);
        verify(executor).execute(eq(submitted), eq(plan), any(), run.capture(), any(), any());
        assertThat(run.getValue().routeBindingId()).isEqualTo(900L);
        assertThat(run.getValue().policyRevision()).isEqualTo(1L);
        verify(routes).verify(eq(submitted), eq(binding));
        assertThat(result.snapshotId()).isEqualTo(900L);
        assertThat(persisted.get().status())
                .isEqualTo(io.saasforge.reporting.domain.execution.ReportExecutionStatus.SUCCEEDED);
        assertThat(persisted.get().snapshotId()).isEqualTo(900L);
        verify(metrics).queueWait(ReportTriggerType.API, Duration.ofSeconds(30));
        verify(metrics).execution(ReportExecutionStatus.RUNNING, ReportTriggerType.API);
        verify(metrics).execution(ReportExecutionStatus.SUCCEEDED, ReportTriggerType.API);
        verify(metrics).snapshotBytes(org.mockito.ArgumentMatchers.longThat(value -> value > 0));
        verify(metrics).stageDuration(eq(ReportingMetrics.Stage.SNAPSHOT_WRITE), any(Duration.class));
        verify(metrics).resources(eq(ReportingMetrics.Resource.SNAPSHOT_FILES),
                org.mockito.ArgumentMatchers.anyLong());
        verify(metrics).repeatRows(0);
        verify(biReadPort).verifyDatasetVersionForInstallation(submitted, 802L, 301L, false);
        verify(biReadPort).verifyMetricVersionForInstallation(submitted, 802L, 401L, false);
        verify(biReadPort, org.mockito.Mockito.never()).verifyDatasetVersionForExecution(any(), any());
        verify(biReadPort, org.mockito.Mockito.never()).verifyMetricVersionForExecution(any(), any());
    }

    @Test
    void actualBiTimeoutFromPinnedDatasetIsRetryableAfterExecutorWrapping() {
        SecurityContext submitted = context(Set.of(100L));
        CompiledReportPlan plan = datasetPlan(List.of());
        AtomicReference<ReportExecution> persisted =
                new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        mockExecutableDefinition(submitted, plan, persisted, ReportVersionStatus.PUBLISHED);
        when(biReadPort.loadPinnedDataset(eq(submitted), any(ReportDatasetLoadRequest.class)))
                .thenThrow(new BiRuntimeException("BI_QUERY_TIMEOUT", "BI query timed out"));
        try (ExecutorService datasetExecutor = Executors.newSingleThreadExecutor()) {
            worker = workerWith(realExecutor(datasetExecutor), transactions);

            ReportExecutionWorkerService.WorkerResult result =
                    worker.execute(1L, 10L, 500L, 600L, "platform");

            assertThat(result.errorCode()).isEqualTo("REPORT_BI_TIMEOUT");
            assertThat(result.retryable()).isTrue();
            verifyNoInteractions(snapshots, snapshotStore);
        }
    }

    @Test
    void cancelDuringDatasetExecutionStopsBeforeSnapshotPersistence() {
        SecurityContext submitted = context(Set.of(100L));
        CompiledReportPlan plan = datasetPlan(List.of(new ReportDatasetOrder("id", ReportSortDirection.ASC)));
        AtomicReference<ReportExecution> persisted =
                new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        mockExecutableDefinition(submitted, plan, persisted, ReportVersionStatus.PUBLISHED);
        when(executions.findById(1L, 10L, 500L))
                .thenAnswer(invocation -> Optional.of(persisted.get()))
                .thenAnswer(invocation -> Optional.of(persisted.get()))
                .thenAnswer(invocation -> Optional.of(persisted.get()))
                .thenAnswer(invocation -> Optional.of(persisted.get().cancel(NOW.plusSeconds(1))));
        when(biReadPort.loadPinnedDataset(eq(submitted), any(ReportDatasetLoadRequest.class)))
                .thenReturn(loadedDataset(300));
        try (ExecutorService datasetExecutor = Executors.newSingleThreadExecutor()) {
            worker = workerWith(realExecutor(datasetExecutor), transactions);

            ReportExecutionWorkerService.WorkerResult result =
                    worker.execute(1L, 10L, 500L, 600L, "platform");

            assertThat(result.errorCode()).isEqualTo("REPORT_EXECUTION_CANCELLED");
            assertThat(result.retryable()).isFalse();
            verifyNoInteractions(snapshots, snapshotStore);
        }
    }

    @Test
    void snapshotInsertRollsBackWhenSuccessTransitionFails() {
        SecurityContext submitted = context(Set.of(100L));
        CompiledReportPlan plan = plan(List.of());
        RollbackAwareTransactions rollbackTransactions = new RollbackAwareTransactions();
        TransactionalExecutionRepository rollbackExecutions = new TransactionalExecutionRepository(
                rollbackTransactions, queued(submitted, plan.compiledPlanDigest()), true);
        PersistedSnapshotRepository rollbackSnapshots = new PersistedSnapshotRepository(rollbackTransactions);
        ReportComputationResult computation = new ReportComputationResult(
                Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW);
        mockExecutableDefinitionWithoutExecutionRepository(submitted, plan, ReportVersionStatus.PUBLISHED);
        when(executor.execute(any(), any(), any(), any(), any(), any())).thenReturn(computation);
        when(snapshotStore.store(any(), any(), any())).thenAnswer(invocation -> {
            io.saasforge.reporting.domain.execution.ReportSnapshotPayload payload = invocation.getArgument(0);
            byte[] encoded = new ReportCanonicalJson().write(payload)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return new ReportSnapshotStore.StoredPayload(
                    io.saasforge.reporting.domain.execution.ReportSnapshotStorageType.INLINE,
                    payload, List.of(), encoded, "test-digest", encoded.length);
        });
        worker = workerWith(executor, rollbackTransactions, rollbackExecutions, rollbackSnapshots);

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_OPTIMISTIC_LOCK");
        assertThat(rollbackTransactions.rollbackCount()).isEqualTo(1);
        assertThat(rollbackSnapshots.findByExecution(1L, 10L, 500L)).isEmpty();
        ReportExecution persisted = rollbackExecutions.findById(1L, 10L, 500L).orElseThrow();
        assertThat(persisted.status()).isEqualTo(ReportExecutionStatus.RUNNING);
        assertThat(persisted.snapshotId()).isNull();
    }

    @Test
    void fileBackedPayloadQuotaIsCheckedBeforeSnapshotStoreWrites() {
        SecurityContext submitted = context(Set.of(100L));
        CompiledReportPlan plan = plan(List.of());
        AtomicReference<ReportExecution> persisted =
                new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        ReportComputationResult computation = new ReportComputationResult(
                Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW);
        ReportingProperties properties = new ReportingProperties();
        properties.getRuntime().setMaximumFileBackedPayloadsPerSnapshot(1);
        mockExecutableDefinition(submitted, plan, persisted, ReportVersionStatus.PUBLISHED);
        when(executor.execute(any(), any(), any(), any(), any(), any())).thenReturn(computation);
        when(snapshotStore.estimateExternalPayloadCount(any(), any())).thenReturn(2L);
        worker = workerWith(executor, transactions, properties);

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.errorCode()).isEqualTo("REPORT_LIMIT_EXCEEDED");
        verify(snapshotStore).estimateExternalPayloadCount(any(), any());
        verify(snapshotStore, org.mockito.Mockito.never()).store(any(), any(), any());
        verifyNoInteractions(snapshots);
    }

    @Test
    void partialFileWriteFailureLogsEachCompletedFileAsAnOrphanCandidate() {
        SecurityContext submitted = context(Set.of(100L));
        CompiledReportPlan plan = plan(List.of());
        AtomicReference<ReportExecution> persisted = new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        ReportComputationResult computation = new ReportComputationResult(
                Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW);
        mockExecutableDefinition(submitted, plan, persisted, ReportVersionStatus.PUBLISHED);
        when(executor.execute(any(), any(), any(), any(), any(), any())).thenReturn(computation);
        when(snapshotStore.store(any(), any(), any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Consumer<ReportSnapshotExternalPayload> completedFile = invocation.getArgument(2);
            completedFile.accept(new ReportSnapshotExternalPayload("sales_lines", io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT, "FILE-001", "application/json+gzip", 2L, 100L, "checksum-001", 0L));
            throw new IllegalStateException("simulated partial write failure");
        });
        Logger logger = (Logger) LoggerFactory.getLogger(ReportExecutionWorkerService.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);

        try {
            ReportExecutionWorkerService.WorkerResult result =
                    worker.execute(1L, 10L, 500L, 600L, "platform");

            assertThat(result.errorCode()).isEqualTo("REPORT_INTERNAL_FAILURE");
            assertThat(events.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                    .contains("snapshotId=900", "fileCode=FILE-001", "checksumSha256=checksum-001",
                            "traceId=worker-trace"));
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pinnedDatasetDependencyIsResolvedOnlyByItsVersionId(boolean secondAlias) {
        SecurityContext submitted = context(Set.of(100L));
        ReportDependency dependency = new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                "sales", 301L, "4", "expected-digest");
        CompiledReportPlan plan = plan(secondAlias ? List.of(dependency,
                new ReportDependency(ReportDependencyType.BI_DATASET_VERSION, "second", 301L, "4", "expected-digest"))
                : List.of(dependency));
        ReportExecution queued = queued(submitted, plan.compiledPlanDigest());
        io.saasforge.reporting.domain.definition.ReportDefinition definition =
                mock(io.saasforge.reporting.domain.definition.ReportDefinition.class);
        io.saasforge.reporting.domain.definition.ReportVersion version =
                mock(io.saasforge.reporting.domain.definition.ReportVersion.class);
        ReportDatasetContract current = mock(ReportDatasetContract.class);

        when(executions.findByIdForUpdate(1L, 10L, 500L)).thenReturn(Optional.of(queued));
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);
        when(definitions.findById(1L, 100L)).thenReturn(Optional.of(definition));
        when(definition.id()).thenReturn(100L);
        when(definition.enabled()).thenReturn(true);
        when(definition.appId()).thenReturn(1L);
        when(versions.findById(1L, 200L)).thenReturn(Optional.of(version));
        when(version.id()).thenReturn(200L);
        when(version.appId()).thenReturn(1L);
        when(version.reportDefinitionId()).thenReturn(100L);
        when(version.status()).thenReturn(
                io.saasforge.reporting.domain.definition.ReportVersionStatus.PUBLISHED);
        when(version.currentDefinitionContentDigest()).thenReturn("a".repeat(64));
        when(planCache.get(new ReportPlanCacheKey(1L, 200L, plan.compiledPlanDigest()))).thenReturn(Optional.of(plan));
        when(dependencies.findByVersion(1L, 200L)).thenReturn(List.of(dependency));
        lenient().when(biReadPort.verifyDatasetVersionForExecution(submitted, 301L)).thenReturn(current);
        when(current.contentDigest()).thenReturn("changed-digest");

        ReportExecutionWorkerService.WorkerResult result =
                worker.execute(1L, 10L, 500L, 600L, "platform");

        assertThat(result.succeeded()).isFalse();
        verify(biReadPort).verifyDatasetVersionForExecution(submitted, 301L);
        verifyNoInteractions(executor, snapshots);
    }

    @Test
    void acceptedNativeBindingRunsItsFrozenArchivedVersionWithoutInstallationAdmission() {
        SecurityContext submitted = context(Set.of(100L));
        var plan = plan(List.of());
        var persisted = new AtomicReference<>(queued(submitted, plan.compiledPlanDigest()));
        mockExecutableDefinition(submitted, plan, persisted, ReportVersionStatus.ARCHIVED);
        var version = versions.findById(1L, 200L).orElseThrow();
        when(version.currentDefinitionContentDigest()).thenReturn("c".repeat(64));
        var routes = io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L);
        var binding = io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(submitted,
                ReportExecutionApplicationService.identity(submitted, "sales"), 900L,
                io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference.nativeVersion("200"),
                "c".repeat(64), 2L, "native-request", "b".repeat(64));
        when(routes.binding(submitted, 900L)).thenReturn(binding);
        when(executor.execute(any(), any(), any(), any(), any(), any()))
                .thenReturn(new ReportComputationResult(Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW));
        when(snapshotStore.store(any(), any(), any())).thenAnswer(invocation -> {
            io.saasforge.reporting.domain.execution.ReportSnapshotPayload payload = invocation.getArgument(0);
            byte[] encoded = new ReportCanonicalJson().write(payload).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return new ReportSnapshotStore.StoredPayload(
                    io.saasforge.reporting.domain.execution.ReportSnapshotStorageType.INLINE,
                    payload, List.of(), encoded, "test-digest", encoded.length);
        });
        worker = new ReportExecutionWorkerService(definitions, versions, dependencies, executions, snapshots, executionContexts,
                ReportParameterProtector.identity(), planCache, biReadPort, new ReportFunctionRegistry(List.of()),
                executor, snapshotStore, new ReportCanonicalJson(), new ReportDigestService(), digests, new ReportingProperties(),
        metrics, ReportNotificationPort.noop(), transactions, Clock.fixed(NOW, ZoneOffset.UTC),
                () -> 900L, () -> routes, new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                        List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));
        var result = worker.execute(1L, 10L, 500L, 600L, "platform");
        assertThat(result.succeeded()).as(result.errorCode()).isTrue();
        verify(routes).verify(submitted, binding);
        verify(versions, org.mockito.Mockito.never()).findForRuntime(any(), any());
    }

    private ReportExecutionWorkerService workerWith(ReportPlanExecutor executor,
                                                    TransactionOperations transactions) {
        return workerWith(executor, transactions, executions, snapshots);
    }

    private ReportExecutionWorkerService workerWith(ReportPlanExecutor executor,
                                                    TransactionOperations transactions,
                                                    ReportingProperties properties) {
        return new ReportExecutionWorkerService(
                definitions, versions, dependencies, executions, snapshots, executionContexts,
                ReportParameterProtector.identity(), planCache, biReadPort,
                new ReportFunctionRegistry(List.of()), executor, snapshotStore,
                new ReportCanonicalJson(), new ReportDigestService(), digests, properties,
        metrics, ReportNotificationPort.noop(), transactions, Clock.fixed(NOW, ZoneOffset.UTC), () -> 900L,
                () -> io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L), new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                        List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));
    }

    private ReportExecutionWorkerService workerWith(ReportNotificationPort notifications) {
        return new ReportExecutionWorkerService(
                definitions, versions, dependencies, executions, snapshots, executionContexts,
                ReportParameterProtector.identity(), planCache, biReadPort,
                new ReportFunctionRegistry(List.of()), executor, snapshotStore,
                new ReportCanonicalJson(), new ReportDigestService(), digests, new ReportingProperties(),
        metrics, notifications, transactions, Clock.fixed(NOW, ZoneOffset.UTC), () -> 900L,
                () -> io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L), new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                        List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));
    }

    private ReportExecutionWorkerService workerWith(ReportPlanExecutor executor,
                                                    TransactionOperations transactions,
                                                    ReportExecutionRepository executions,
                                                    ReportResultSnapshotRepository snapshots) {
        return new ReportExecutionWorkerService(
                definitions, versions, dependencies, executions, snapshots, executionContexts,
                ReportParameterProtector.identity(), planCache, biReadPort,
                new ReportFunctionRegistry(List.of()), executor, snapshotStore,
                new ReportCanonicalJson(), new ReportDigestService(), digests, new ReportingProperties(),
        metrics, ReportNotificationPort.noop(), transactions, Clock.fixed(NOW, ZoneOffset.UTC), () -> 900L,
                () -> io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L), new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                        List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));
    }

    private void mockExecutableDefinition(SecurityContext submitted, CompiledReportPlan plan,
                                          AtomicReference<ReportExecution> persisted,
                                          ReportVersionStatus status) {
        mockExecutableDefinitionWithoutExecutionRepository(submitted, plan, status);
        when(executions.findByIdForUpdate(1L, 10L, 500L))
                .thenAnswer(invocation -> Optional.of(persisted.get()));
        lenient().when(executions.findById(1L, 10L, 500L))
                .thenAnswer(invocation -> Optional.of(persisted.get()));
        lenient().doAnswer(invocation -> {
            persisted.set(invocation.getArgument(1));
            return null;
        }).when(executions).transition(any(), any());
    }

    private void mockExecutableDefinitionWithoutExecutionRepository(SecurityContext submitted, CompiledReportPlan plan,
                                                                    ReportVersionStatus status) {
        io.saasforge.reporting.domain.definition.ReportDefinition definition =
                mock(io.saasforge.reporting.domain.definition.ReportDefinition.class);
        io.saasforge.reporting.domain.definition.ReportVersion version =
                mock(io.saasforge.reporting.domain.definition.ReportVersion.class);
        when(executionContexts.reload(17L, 10L, 1L, "platform")).thenReturn(submitted);
        when(definitions.findById(1L, 100L)).thenReturn(Optional.of(definition));
        when(definition.id()).thenReturn(100L);
        when(definition.appId()).thenReturn(1L);
        when(definition.enabled()).thenReturn(true);
        when(versions.findById(1L, 200L)).thenReturn(Optional.of(version));
        when(version.id()).thenReturn(200L);
        when(version.appId()).thenReturn(1L);
        when(version.reportDefinitionId()).thenReturn(100L);
        when(version.status()).thenReturn(status);
        when(version.currentDefinitionContentDigest()).thenReturn("a".repeat(64));
        when(version.payload()).thenReturn(reportDefinition());
        when(planCache.get(new ReportPlanCacheKey(1L, 200L, plan.compiledPlanDigest()))).thenReturn(Optional.of(plan));
        when(dependencies.findByVersion(1L, 200L)).thenReturn(List.of());
    }

    private ReportPlanExecutor realExecutor(ExecutorService datasets) {
        ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator(BuiltInReportFunctions.createRegistry());
        ReportAggregateEvaluator aggregateEvaluator = new ReportAggregateEvaluator();
        return new ReportPlanExecutor(biReadPort, evaluator,
                new ReportRepeatRegionEvaluator(evaluator, aggregateEvaluator), aggregateEvaluator,
                datasets, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static CompiledReportPlan datasetPlan(List<ReportDatasetOrder> orderBy) {
        ReportDefinitionPayload definition = reportDefinition(orderBy);
        Map<String, ReportPlanNode> nodes = Map.of(
                "dataset:sales", new ReportPlanNode.DatasetNode(
                        "dataset:sales", "sales", 301L, List.of()));
        return plan(definition, nodes, List.of(new ReportPlanLayer(List.of("dataset:sales"))), List.of());
    }

    private static ReportDefinitionPayload reportDefinition() {
        return reportDefinition(List.of());
    }

    private static ReportDefinitionPayload reportDefinition(List<ReportDatasetOrder> orderBy) {
        return new ReportDefinitionPayload(1, "Report", List.of(),
                List.of(new ReportDatasetBinding("sales", 301L, Map.of(),
                        List.of("id"), orderBy, Set.of("id"), 10_000)),
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Sheet",
                        List.of(), List.of(), List.of()))),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("Asia/Hong_Kong"), Locale.ENGLISH);
    }

    private static ReportDatasetLoadResult loadedDataset(int rows) {
        List<ReportRow> reportRows = java.util.stream.IntStream.range(0, rows)
                .mapToObj(index -> new ReportRow(Map.of("id", ReportScalar.number(Integer.toString(rows - index)))))
                .toList();
        ReportTable table = new ReportTable(List.of(new ReportColumn("id", ReportValueType.NUMBER)), reportRows);
        return new ReportDatasetLoadResult(301L, table, false, NOW, "dataset-stamp");
    }

    private static CompiledReportPlan plan(List<ReportDependency> dependencies) {
        return plan(new ReportCanonicalJson().tree(Map.of()), Map.of(), List.of(), dependencies);
    }

    private static CompiledReportPlan plan(ReportDefinitionPayload definition,
                                           Map<String, ReportPlanNode> nodes,
                                           List<ReportPlanLayer> layers,
                                           List<ReportDependency> dependencies) {
        return plan(new ReportCanonicalJson().tree(definition), nodes, layers, dependencies);
    }

    private static CompiledReportPlan plan(tools.jackson.databind.JsonNode canonicalDefinition,
                                           Map<String, ReportPlanNode> nodes,
                                           List<ReportPlanLayer> layers,
                                           List<ReportDependency> dependencies) {
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        Map<String, Object> provisional = new LinkedHashMap<>();
        provisional.put("compilerVersion", "report-compiler-v1");
        provisional.put("schemaVersion", 1);
        provisional.put("canonicalDefinition", canonicalDefinition);
        provisional.put("definitionContentDigest", "definition-digest");
        provisional.put("nodes", nodes);
        provisional.put("layers", layers);
        provisional.put("dependencies", dependencies);
        String digest = new ReportDigestService().compiledPlanDigest(canonicalJson.write(provisional));
        return new CompiledReportPlan("report-compiler-v1", 1, canonicalDefinition,
                nodes, layers, dependencies, "definition-digest", digest);
    }

    private ReportExecution queued(SecurityContext context) {
        return queued(context, "plan-digest");
    }

    private ReportExecution queued(SecurityContext context, String planDigest) {
        return ReportExecution.queue(500L, 1L, 10L, 100L, 200L, 17L, 17L, 600L,
                "same-key", ReportTriggerType.API,
                new ReportParameterEnvelope(Map.of()),
                digests.parameters(Map.of()), digests.dataScope(context), digests.securityContext(context),
                planDigest, NOW.minusSeconds(30), 900L);
    }

    private static final class RollbackAwareTransactions implements TransactionOperations {
        private final ThreadLocal<List<Runnable>> stagedOperations = new ThreadLocal<>();
        private final AtomicInteger rollbackCount = new AtomicInteger();

        @Override
        public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
            List<Runnable> staged = new ArrayList<>();
            stagedOperations.set(staged);
            try {
                T result = action.doInTransaction(mock(TransactionStatus.class));
                staged.forEach(Runnable::run);
                return result;
            } catch (RuntimeException exception) {
                rollbackCount.incrementAndGet();
                throw exception;
            } finally {
                stagedOperations.remove();
            }
        }

        private void afterCommit(Runnable operation) {
            List<Runnable> staged = stagedOperations.get();
            if (staged == null) {
                operation.run();
                return;
            }
            staged.add(operation);
        }

        private int rollbackCount() {
            return rollbackCount.get();
        }
    }

    private static final class TransactionalExecutionRepository implements ReportExecutionRepository {
        private final RollbackAwareTransactions transactions;
        private final ConcurrentHashMap<Long, ReportExecution> executions = new ConcurrentHashMap<>();
        private final boolean failSuccessTransition;

        private TransactionalExecutionRepository(RollbackAwareTransactions transactions,
                                                 ReportExecution initial,
                                                 boolean failSuccessTransition) {
            this.transactions = transactions;
            this.executions.put(initial.id(), initial);
            this.failSuccessTransition = failSuccessTransition;
        }

        @Override
        public void insert(ReportExecution execution) {
            transactions.afterCommit(() -> executions.put(execution.id(), execution));
        }

        @Override
        public Optional<ReportExecution> findById(Long sourceAppId, Long tenantId, Long id) {
            return Optional.ofNullable(executions.get(id))
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ReportExecution> findRetentionCandidateForUpdate(Long app, Long tenant, Long id, Instant cutoff) {
            throw new UnsupportedOperationException("retention is outside this execution fixture");
        }

        @Override
        public Optional<ReportExecution> findByIdForUpdate(Long sourceAppId, Long tenantId, Long id) {
            return findById(sourceAppId, tenantId, id);
        }

        @Override
        public Optional<ReportExecution> findByIdempotency(Long sourceAppId, Long tenantId,
                                                           Long reportVersionId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public void lockTenantSubmission(Long sourceAppId, Long tenantId) {
        }

        @Override
        public long countActive(Long sourceAppId, Long tenantId) {
            return 0;
        }

        @Override
        public void transition(ReportExecution current, ReportExecution next) {
            if (failSuccessTransition && next.status() == ReportExecutionStatus.SUCCEEDED) {
                throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK,
                        "REPORT_OPTIMISTIC_LOCK");
            }
            transactions.afterCommit(() -> executions.put(next.id(), next));
        }

        @Override
        public List<ReportExecution> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff,
                                                             Instant cursorAt, Long cursorId, int limit) {
            return List.of();
        }

        @Override
        public int deleteTerminalWithoutSnapshot(Long sourceAppId, Long tenantId,
                                                 List<Long> executionIds, Instant cutoff) {
            return 0;
        }

        @Override
        public long countSubmittedSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
            throw new AssertionError("Unused repository capability: countSubmittedSince");
        }
}

    private static final class PersistedSnapshotRepository implements ReportResultSnapshotRepository {
        private final RollbackAwareTransactions transactions;
        private final ConcurrentHashMap<Long, ReportResultSnapshot> snapshots = new ConcurrentHashMap<>();

        private PersistedSnapshotRepository(RollbackAwareTransactions transactions) {
            this.transactions = transactions;
        }

        @Override
        public void insert(ReportResultSnapshot snapshot) {
            transactions.afterCommit(() -> snapshots.put(snapshot.id(), snapshot));
        }

        @Override
        public Optional<ReportResultSnapshot> findById(Long sourceAppId, Long tenantId, Long id) {
            return Optional.ofNullable(snapshots.get(id))
                    .filter(snapshot -> snapshot.sourceAppId().equals(sourceAppId))
                    .filter(snapshot -> snapshot.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ReportResultSnapshot> findByExecutionForUpdate(Long app, Long tenant, Long id) {
            throw new UnsupportedOperationException("retention is outside this execution fixture");
        }

        @Override
        public Optional<ReportResultSnapshot> findByExecution(Long sourceAppId, Long tenantId, Long executionId) {
            return snapshots.values().stream()
                    .filter(snapshot -> snapshot.sourceAppId().equals(sourceAppId))
                    .filter(snapshot -> snapshot.tenantId().equals(tenantId))
                    .filter(snapshot -> snapshot.executionId().equals(executionId))
                    .findFirst();
        }

        @Override
        public List<ReportResultSnapshot> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff,
                                                                  Instant cursorAt, Long cursorId, int limit) {
            return List.of();
        }

        @Override
        public int deleteByIds(Long sourceAppId, Long tenantId, List<Long> snapshotIds, Instant cutoff) {
            return 0;
        }

        @Override
        public int deleteInlineByExecutionIds(Long sourceAppId, Long tenantId,
                                              List<Long> executionIds, Instant cutoff) {
            return 0;
        }
    }

    private static SecurityContext context(Set<Long> orgIds) {
        return context(orgIds, Set.of("report:execution:run"));
    }

    private static SecurityContext context(Set<Long> orgIds, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(10L, "tenant-10", "ADMIN", "Tenant 10", 1),
                new AppContext(1L, "platform", "Platform Console", 1), Set.of(10L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "User 17", "INTERNAL"),
                Set.of("REPORT_RUNNER"), permissions, List.of(),
                100L, orgIds, Set.of(), "worker-trace", AuthenticationMethod.BEARER, null);
    }

    private static final class RecordingReportNotificationPort implements ReportNotificationPort {
        private final List<EventContext> contexts = new ArrayList<>();
        private final List<ReportingNotificationEvent> events = new ArrayList<>();

        @Override
        public void publish(EventContext context, ReportingNotificationEvent event) {
            contexts.add(context);
            events.add(event);
        }
    }
}
