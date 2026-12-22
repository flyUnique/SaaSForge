package io.saasforge.reporting.application.export;

import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExportCompletionPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.event.model.EventContext;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportingNotificationEvent;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.argThat;

class ReportExportWorkerServiceTest {
    @Test
    void missingExportRowReturnsRetryableNotReadyFailure() {
        ReportExportRepository exports = mock(ReportExportRepository.class);
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.empty());
        ReportExportWorkerService worker = worker(exports, mock(ReportExecutionContextPort.class),
                mock(ReportSnapshotAccessAuthorizer.class));

        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

        assertThat(result.retryable()).isTrue();
        assertThat(result.errorCode()).isEqualTo("REPORT_EXPORT_NOT_READY");
        verify(exports, never()).transition(any(), any());
    }

    @Test
    void identityMismatchRejectsWrongJobWithoutChangingLegitimateExport() {
        ReportExport queued = ReportExport.queued(1L, 1L, 10L, 401L, "request-1", ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(queued));
        ReportExportWorkerService worker = worker(exports, mock(ReportExecutionContextPort.class),
                mock(ReportSnapshotAccessAuthorizer.class));
        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(701L));
        assertThat(result.status()).isEqualTo(ReportExportStatus.FAILED);
        verify(exports, never()).transition(any(), any());
    }

    @Test
    void exportSuccessPublishesFullContextAndLowSensitivePayloadWithoutFileCode() {
        ReportExport queued = ReportExport.queued(1L, 1L, 10L, 401L, "request-1",
                ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        ReportResultSnapshotRepository snapshots = mock(ReportResultSnapshotRepository.class);
        ReportVersionRepository versions = mock(ReportVersionRepository.class);
        ReportWorkbookXlsxAssembler assembler = mock(ReportWorkbookXlsxAssembler.class);
        ReportFilePort files = mock(ReportFilePort.class);
        ReportExecutionContextPort contexts = mock(ReportExecutionContextPort.class);
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        ReportExecution execution = mock(ReportExecution.class);
        ReportVersion version = mock(ReportVersion.class);
        SecurityContext context = context(Set.of("report:snapshot:export"), "trace-export");
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(queued));
        when(contexts.reload(9L, 10L, 1L, "platform")).thenReturn(context);
        when(authorizer.authorizeBackgroundExport(context, 401L)).thenReturn(
                new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(snapshot, execution));
        when(snapshot.reportVersionId()).thenReturn(500L);
        when(versions.findForRuntime(1L, 500L)).thenReturn(Optional.of(version));
        when(assembler.writeExport(any(), eq(snapshot), org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(workbook());
        when(files.save(any())).thenReturn(new ReportFilePort.StoredFile(
                "private-file-code", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                1L, "digest"));
        ReportExportWorkerService worker = new ReportExportWorkerService(
                exports, versions, assembler, files, contexts, authorizer,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), notifications, completion(exports));

        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

        assertThat(result.status()).isEqualTo(ReportExportStatus.SUCCEEDED);
        assertThat(notifications.events).hasSize(1);
        assertThat(notifications.events.getFirst().eventType()).isEqualTo("report.export.succeeded");
        assertThat(notifications.contexts.getFirst().values())
                .containsEntry("tenantId", "10")
                .containsEntry("sourceAppId", "1")
                .containsEntry("sourceAppCode", "platform")
                .containsEntry("sourceAppName", "Platform Console")
                .containsEntry("sourceAppVersion", "0")
                .containsEntry("principalType", "SYS_USER")
                .containsEntry("principalId", "9")
                .containsEntry("principalName", "User")
                .containsEntry("traceId", "trace-export");
        assertThat(notifications.events.getFirst().payload())
                .containsEntry("exportId", 1L)
                .containsEntry("snapshotId", 401L)
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("createdBy", 9L)
                .containsEntry("traceId", "trace-export")
                .doesNotContainKeys("fileCode", "fileUrl", "parameters", "rows", "sql", "token");
    }

    @Test
    void exportFailureAfterTrustedContextReloadPreservesTraceInContextAndPayload() {
        ReportExport queued = ReportExport.queued(1L, 1L, 10L, 401L, "request-1",
                ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        ReportExecutionContextPort contexts = mock(ReportExecutionContextPort.class);
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        SecurityContext context = context(Set.of("report:snapshot:export"), "trace-failure");
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(queued));
        when(contexts.reload(9L, 10L, 1L, "platform")).thenReturn(context);
        when(authorizer.authorizeBackgroundExport(context, 401L)).thenThrow(
                new ReportingRuntimeException(ReportingErrorCode.SECURITY_CONTEXT_CHANGE,
                        "REPORT_SECURITY_CONTEXT_CHANGED"));
        ReportExportWorkerService worker = new ReportExportWorkerService(
                exports, mock(ReportVersionRepository.class), mock(ReportWorkbookXlsxAssembler.class),
                mock(ReportFilePort.class), contexts, authorizer, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                notifications, completion(exports));

        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

        assertThat(result.status()).isEqualTo(ReportExportStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo("REPORT_SECURITY_CONTEXT_CHANGED");
        assertThat(notifications.events).hasSize(1);
        assertThat(notifications.events.getFirst().eventType()).isEqualTo("report.export.failed");
        assertThat(notifications.contexts.getFirst().values()).containsEntry("traceId", "trace-failure");
        assertThat(notifications.events.getFirst().payload())
                .containsEntry("traceId", "trace-failure")
                .containsEntry("errorCode", "REPORT_SECURITY_CONTEXT_CHANGED");
    }

    @Test
    void exportFailureBeforeContextReloadUsesFallbackContextFromPersistedIdentity() {
        ReportExport queued = ReportExport.queued(1L, 1L, 10L, 401L, "request-1",
                ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(queued));
        ReportExportWorkerService worker = new ReportExportWorkerService(
                exports, mock(ReportVersionRepository.class), mock(ReportWorkbookXlsxAssembler.class),
                mock(ReportFilePort.class), mock(ReportExecutionContextPort.class),
                mock(ReportSnapshotAccessAuthorizer.class), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                notifications, completion(exports));

        try {
            TraceContext.setTraceId("trace-before-reload");

            ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

            assertThat(result.status()).isEqualTo(ReportExportStatus.FAILED);
            assertThat(notifications.contexts.getFirst().values())
                    .containsEntry("executionScope", "APP")
                    .containsEntry("tenantId", "10")
                    .containsEntry("sourceAppId", "1")
                    .containsEntry("sourceAppCode", "platform")
                    .containsEntry("principalType", "SYS_USER")
                    .containsEntry("principalId", "9")
                    .containsEntry("traceId", "trace-before-reload");
            assertThat(notifications.events.getFirst().payload()).containsEntry("traceId", "trace-before-reload");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void reloadsAndBindsTrustedContextForExportFileUpload() {
        ReportExport queued = ReportExport.queued(1L, 1L, 10L, 401L, "request-1", ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        ReportResultSnapshotRepository snapshots = mock(ReportResultSnapshotRepository.class);
        ReportVersionRepository versions = mock(ReportVersionRepository.class);
        ReportWorkbookXlsxAssembler assembler = mock(ReportWorkbookXlsxAssembler.class);
        ReportFilePort files = mock(ReportFilePort.class);
        ReportExecutionContextPort contexts = mock(ReportExecutionContextPort.class);
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        ReportExecution execution = mock(ReportExecution.class);
        ReportVersion version = mock(ReportVersion.class);
        SecurityContext context = new SecurityContext(new TenantContext(10L, "tenant", "TCSP", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9L, "User", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of(), java.util.List.of(), "trace");
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(queued));
        when(authorizer.authorizeBackgroundExport(context, 401L)).thenReturn(
                new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(snapshot, execution));
        when(snapshot.reportVersionId()).thenReturn(500L);
        when(versions.findForRuntime(1L, 500L)).thenReturn(Optional.of(version));
        when(contexts.reload(9L, 10L, 1L, "platform")).thenReturn(context);
        when(assembler.writeExport(any(), eq(snapshot), org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(new io.saasforge.reporting.application.port.ReportSpreadsheetPort.GeneratedWorkbook("export.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[] {1}, "digest"));
        when(files.save(any())).thenAnswer(invocation -> {
            assertThat(SecurityContextHolder.requireContext()).isSameAs(context);
            assertThat(invocation.getArgument(0, ReportFilePort.WriteRequest.class).bizRole()).isEqualTo("EXPORT_XLSX");
            return new ReportFilePort.StoredFile("file-1", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 1L, "digest");
        });

        ReportExportWorkerService worker = new ReportExportWorkerService(exports, versions, assembler, files,
                contexts, authorizer, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), completion(exports));
        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

        assertThat(result.status()).isEqualTo(ReportExportStatus.SUCCEEDED);
        assertThat(SecurityContextHolder.getContext()).isEmpty();
        verify(files).save(any());
        verify(authorizer).authorizeBackgroundExport(context, 401L);
    }

    @Test
    void runningExportCanResumeAfterARetryableWorkerInterruption() {
        ReportExport running = ReportExport.queued(1L, 1L, 10L, 401L, "request-1",
                ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH).start(Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        ReportVersionRepository versions = mock(ReportVersionRepository.class);
        ReportWorkbookXlsxAssembler assembler = mock(ReportWorkbookXlsxAssembler.class);
        ReportFilePort files = mock(ReportFilePort.class);
        ReportExecutionContextPort contexts = mock(ReportExecutionContextPort.class);
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        ReportVersion version = mock(ReportVersion.class);
        ReportExecution execution = mock(ReportExecution.class);
        SecurityContext context = context(Set.of(
                "report:snapshot:export", "report:snapshot:view", "report:definition:read"));
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(running));
        when(contexts.reload(9L, 10L, 1L, "platform")).thenReturn(context);
        when(authorizer.authorizeBackgroundExport(context, 401L)).thenReturn(
                new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(snapshot, execution));
        when(snapshot.reportVersionId()).thenReturn(500L);
        when(versions.findForRuntime(1L, 500L)).thenReturn(Optional.of(version));
        when(assembler.writeExport(any(), eq(snapshot), org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(workbook());
        when(files.save(any())).thenReturn(new ReportFilePort.StoredFile(
                "file-1", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 1L, "digest"));
        ReportExportWorkerService worker = new ReportExportWorkerService(
                exports, versions, assembler, files, contexts, authorizer,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), completion(exports));

        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

        assertThat(result.status()).isEqualTo(ReportExportStatus.SUCCEEDED);
        verify(exports, never()).transition(eq(running), argThat(value -> value.status() == ReportExportStatus.RUNNING));
    }

    @Test
    void changedFreshSecurityContextPermanentlyRejectsTheExport() {
        ReportExport queued = ReportExport.queued(1L, 1L, 10L, 401L, "request-1",
                ReportExportFormat.XLSX, 700L, 9L, Instant.EPOCH);
        ReportExportRepository exports = mock(ReportExportRepository.class);
        ReportExecutionContextPort contexts = mock(ReportExecutionContextPort.class);
        ReportSnapshotAccessAuthorizer authorizer = mock(ReportSnapshotAccessAuthorizer.class);
        SecurityContext changed = context(Set.of(
                "report:snapshot:export", "report:snapshot:view", "report:definition:read"));
        when(exports.findById(1L, 10L, 1L)).thenReturn(Optional.of(queued));
        when(contexts.reload(9L, 10L, 1L, "platform")).thenReturn(changed);
        when(authorizer.authorizeBackgroundExport(changed, 401L)).thenThrow(
                new ReportingRuntimeException(ReportingErrorCode.SECURITY_CONTEXT_CHANGE,
                        "REPORT_SECURITY_CONTEXT_CHANGED"));
        ReportWorkbookXlsxAssembler assembler = mock(ReportWorkbookXlsxAssembler.class);
        ReportExportWorkerService worker = new ReportExportWorkerService(
                exports, mock(ReportVersionRepository.class), assembler, mock(ReportFilePort.class),
                contexts, authorizer, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), completion(exports));

        ReportExportWorkerService.WorkerResult result = worker.execute(attempt(700L));

        assertThat(result.retryable()).isFalse();
        assertThat(result.errorCode()).isEqualTo("REPORT_SECURITY_CONTEXT_CHANGED");
        verifyNoInteractions(assembler);
    }

    static ReportExportCompletionPort completion(ReportExportRepository exports) {
        return (attempt, running, terminal) -> {
            exports.transition(running, terminal);
            return true;
        };
    }

    private static ReportExportAttempt attempt(Long jobId) {
        return new ReportExportAttempt(1L, 10L, jobId, 1L, 401L, "platform", 9L, 1, Instant.EPOCH, false);
    }

    private static ReportExportWorkerService worker(
            ReportExportRepository exports,
            ReportExecutionContextPort contexts,
            ReportSnapshotAccessAuthorizer authorizer
    ) {
        return new ReportExportWorkerService(
                exports, mock(ReportVersionRepository.class), mock(ReportWorkbookXlsxAssembler.class),
                mock(ReportFilePort.class), contexts, authorizer,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), completion(exports));
    }

    private static SecurityContext context(Set<String> permissions) {
        return context(permissions, "trace");
    }

    private static SecurityContext context(Set<String> permissions, String traceId) {
        return new SecurityContext(new TenantContext(10L, "tenant", "TCSP", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9L, "User", "INTERNAL"),
                java.util.Set.of(), permissions, java.util.List.of(), traceId);
    }

    private static io.saasforge.reporting.application.port.ReportSpreadsheetPort.GeneratedWorkbook workbook() {
        return new io.saasforge.reporting.application.port.ReportSpreadsheetPort.GeneratedWorkbook(
                "export.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[] {1}, "digest");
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
