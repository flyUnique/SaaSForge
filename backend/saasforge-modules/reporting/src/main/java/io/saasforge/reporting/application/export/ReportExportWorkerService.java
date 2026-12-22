package io.saasforge.reporting.application.export;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.common.ReportingEventContexts;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportExportCompletionPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.reporting.domain.event.ReportingEventPayloads;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;

import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

public final class ReportExportWorkerService {

    private static final String EXPORT_NOT_READY = "REPORT_EXPORT_NOT_READY";

    private final ReportExportRepository exports;
    private final ReportExportCompletionPort completion;
    private final ReportVersionRepository versions;
    private final ReportWorkbookXlsxAssembler assembler;
    private final ReportArtifactRenderPort artifactRenderer;
    private final ReportFilePort files;
    private final ReportExecutionContextPort contexts;
    private final ReportSnapshotAccessAuthorizer authorizer;
    private final ReportSnapshotApplicationService snapshots;
    private final Clock clock;
    private final ReportNotificationPort notifications;
    private final Supplier<ReportBusinessSnapshotApplicationService> business;

    public ReportExportWorkerService(
            ReportExportRepository exports,
            ReportVersionRepository versions,
            ReportWorkbookXlsxAssembler assembler,
            ReportFilePort files,
            ReportExecutionContextPort contexts,
            ReportSnapshotAccessAuthorizer authorizer,
            Clock clock,
            ReportExportCompletionPort completion
    ) {
        this(exports, versions, assembler, files, contexts, authorizer, clock, ReportNotificationPort.noop(), completion);
    }

    public ReportExportWorkerService(
            ReportExportRepository exports,
            ReportVersionRepository versions,
            ReportWorkbookXlsxAssembler assembler,
            ReportFilePort files,
            ReportExecutionContextPort contexts,
            ReportSnapshotAccessAuthorizer authorizer,
            Clock clock,
            ReportNotificationPort notifications,
            ReportExportCompletionPort completion
    ) {
        this(exports, versions, assembler, null, files, contexts, authorizer, null, clock, notifications, () -> null, completion);
    }

    public ReportExportWorkerService(
            ReportExportRepository exports,
            ReportVersionRepository versions,
            ReportWorkbookXlsxAssembler assembler,
            ReportArtifactRenderPort artifactRenderer,
            ReportFilePort files,
            ReportExecutionContextPort contexts,
            ReportSnapshotAccessAuthorizer authorizer,
            ReportSnapshotApplicationService snapshots,
            Clock clock,
            ReportExportCompletionPort completion
    ) {
        this(exports, versions, assembler, artifactRenderer, files, contexts, authorizer, snapshots, clock,
                ReportNotificationPort.noop(), completion);
    }

    public ReportExportWorkerService(
            ReportExportRepository exports,
            ReportVersionRepository versions,
            ReportWorkbookXlsxAssembler assembler,
            ReportArtifactRenderPort artifactRenderer,
            ReportFilePort files,
            ReportExecutionContextPort contexts,
            ReportSnapshotAccessAuthorizer authorizer,
            ReportSnapshotApplicationService snapshots,
            Clock clock,
            ReportNotificationPort notifications,
            ReportExportCompletionPort completion
    ) {
        this(exports, versions, assembler, artifactRenderer, files, contexts, authorizer, snapshots, clock, notifications, () -> null, completion);
    }

    public ReportExportWorkerService(ReportExportRepository exports, ReportVersionRepository versions,
            ReportWorkbookXlsxAssembler assembler, ReportArtifactRenderPort artifactRenderer, ReportFilePort files,
            ReportExecutionContextPort contexts, ReportSnapshotAccessAuthorizer authorizer,
            ReportSnapshotApplicationService snapshots, Clock clock, ReportNotificationPort notifications,
            Supplier<ReportBusinessSnapshotApplicationService> business, ReportExportCompletionPort completion) {
        this.business = Objects.requireNonNull(business, "business");
        this.exports = Objects.requireNonNull(exports, "exports");
        this.completion = Objects.requireNonNull(completion, "completion");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.assembler = Objects.requireNonNull(assembler, "assembler");
        this.artifactRenderer = artifactRenderer;
        this.files = Objects.requireNonNull(files, "files");
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.authorizer = Objects.requireNonNull(authorizer, "authorizer");
        this.snapshots = snapshots;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
    }

    public WorkerResult execute(ReportExportAttempt attempt) {
        Long sourceAppId = attempt.sourceAppId();
        Long tenantId = attempt.tenantId();
        Long exportId = attempt.exportId();
        String sourceAppCode = attempt.sourceAppCode();
        ReportExport current = exports.findById(sourceAppId, tenantId, exportId).orElse(null);
        if (current == null) {
            return WorkerResult.failure(exportId, EXPORT_NOT_READY, true);
        }
        if (!attempt.matchesExport(current)) {
            return WorkerResult.failed(exportId, "REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
        }
        if (current.status() == ReportExportStatus.SUCCEEDED) {
            return WorkerResult.success(exportId, current.fileCode());
        }
        if (current.status() == ReportExportStatus.FAILED
                || current.status() == ReportExportStatus.CANCELLED) {
            return WorkerResult.failure(exportId,
                    current.errorCode() == null ? "REPORT_STATE_CONFLICT" : current.errorCode(), false);
        }

        if (attempt.managedOutput() != files.usesManagedExportStorage()) {
            return WorkerResult.failure(exportId, "REPORT_EXPORT_STORAGE_HANDOFF_REQUIRED", false);
        }

        ReportExport running;
        try {
            running = start(current);
        } catch (ReportingRuntimeException exception) {
            if (exception.getErrorCode() == ReportingErrorCode.OPTIMISTIC_LOCK) {
                return WorkerResult.failure(exportId, EXPORT_NOT_READY, true);
            }
            throw exception;
        }

        SecurityContext context = null;
        try {
            context = contexts.reload(running.requestedBy(), tenantId, sourceAppId, sourceAppCode);
            requireTrustedContext(context, running.requestedBy(), tenantId, sourceAppId, sourceAppCode);
            ReportFilePort.StoredFile file = writeResult(context, running, attempt);
            ReportExport complete = running.succeed(
                    file.fileCode(), file.checksumSha256(), clock.instant());
            if (!completion.complete(attempt, running, complete)) {
                return WorkerResult.failure(exportId, EXPORT_NOT_READY, true);
            }
            String eventTraceId = ReportingEventContexts.effectiveTraceId(context.traceId());
            notifications.publish(ReportingEventContexts.from(context),
                    ReportingEventPayloads.exportSucceeded(complete, eventTraceId));
            return WorkerResult.success(exportId, file.fileCode());
        } catch (ReportingRuntimeException exception) {
            if (exception.getErrorCode() == ReportingErrorCode.OPTIMISTIC_LOCK) {
                return WorkerResult.failure(exportId, EXPORT_NOT_READY, true);
            }
            return persistFailure(attempt, running, stableCode(exception), context);
        } catch (RuntimeException exception) {
            String code = "REPORT_EXECUTION_CONTEXT_MISMATCH".equals(exception.getMessage())
                    ? "REPORT_ASYNC_JOB_IDENTITY_MISMATCH"
                    : ReportingErrorCode.INTERNAL_FAILURE.externalCode();
            return persistFailure(attempt, running, code, context);
        }
    }

    private ReportFilePort.StoredFile writeResult(SecurityContext context, ReportExport running, ReportExportAttempt attempt) {
        var authorized = authorize(context, running);
        var recovered = withContext(context, () -> files.recoverExport(attempt));
        if (recovered.isPresent()) return recovered.get();
        return running.format() == ReportExportFormat.XLSX
                ? writeWorkbook(context, running, attempt, authorized)
                : writeArtifact(context, running, attempt, authorized);
    }

    private ReportFilePort.StoredFile writeWorkbook(
            SecurityContext context, ReportExport running, ReportExportAttempt attempt,
            ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized
    ) {
        var snapshot = authorized.snapshot();
        var version = versions.findForRuntime(attempt.sourceAppId(), snapshot.reportVersionId())
                .orElseThrow(() -> new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND"));
        var workbook = assembler.writeExport(version.payload(), snapshot, running.annotation(), attempt);
        return withContext(context, () -> files.save(new ReportFilePort.WriteRequest(
                attempt.sourceAppId(), attempt.tenantId(), running.snapshotId(), workbook.filename(), workbook.contentType(),
                workbook.checksumSha256(), workbook.bytes(), "EXPORT_XLSX", attempt)));
    }

    private ReportFilePort.StoredFile writeArtifact(
            SecurityContext context, ReportExport running, ReportExportAttempt attempt,
            ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized
    ) {
        if (snapshots == null || artifactRenderer == null) {
            throw new ReportingRuntimeException(ReportingErrorCode.EXPORT_UNSUPPORTED, "REPORT_EXPORT_UNSUPPORTED");
        }
        var source = snapshots.getForExport(authorized, attempt);
        var viewer = source.rendererSnapshot();
        var presentation = viewer.presentation();
        RenderArtifactResult artifact = artifactRenderer.renderAuthorized(new RenderArtifactRequest(
                attempt.sourceAppId(), attempt.tenantId(), running.snapshotId(), viewer.reportVersionId(), presentation.viewType(),
                presentation.rendererKey(), presentation.rendererContractVersion(), running.format(), viewer.locale(),
                viewer.zoneId(), presentation.rendererConfig() == null
                        ? JsonNodeFactory.instance.objectNode() : presentation.rendererConfig(), running.annotation()),
                source.snapshotResult().payload());
        return withContext(context, () -> files.save(new ReportFilePort.WriteRequest(
                attempt.sourceAppId(), attempt.tenantId(), running.snapshotId(), artifactFilename(running), artifact.contentType(),
                artifact.payloadDigest(), artifact.content(), artifactRole(running.format()), attempt)));
    }

    private ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorize(SecurityContext context, ReportExport running) {
        if (running.businessReference() == null) return requireAuthorizer().authorizeBackgroundExport(context, running.snapshotId());
        var service = business.get();
        if (service == null) throw new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
        return service.authorizeBackgroundExport(context, running.businessReference(), running.snapshotId());
    }

    private ReportSnapshotAccessAuthorizer requireAuthorizer() {
        if (authorizer == null) {
            throw new ReportingRuntimeException(ReportingErrorCode.EXPORT_UNSUPPORTED, "REPORT_EXPORT_UNSUPPORTED");
        }
        return authorizer;
    }

    private static String artifactFilename(ReportExport export) {
        return "report-snapshot-" + export.snapshotId()
                + (export.format() == ReportExportFormat.PDF ? ".pdf" : ".png");
    }

    private static String artifactRole(ReportExportFormat format) {
        return format == ReportExportFormat.PDF ? "EXPORT_PDF" : "EXPORT_PNG";
    }

    private ReportExport start(ReportExport current) {
        if (current.status() == ReportExportStatus.RUNNING) {
            return current;
        }
        ReportExport running = current.start(clock.instant());
        exports.transition(current, running);
        return running;
    }

    private WorkerResult persistFailure(
            ReportExportAttempt attempt,
            ReportExport running,
            String code,
            SecurityContext context
    ) {
        try {
            ReportExport failed = running.fail(code, code, clock.instant());
            if (!completion.complete(attempt, running, failed)) {
                return WorkerResult.failure(running.id(), EXPORT_NOT_READY, true);
            }
            String eventTraceId = context == null
                    ? ReportingEventContexts.effectiveTraceId(null)
                    : ReportingEventContexts.effectiveTraceId(context.traceId());
            notifications.publish(context == null
                            ? ReportingEventContexts.fallback(
                            failed.sourceAppId(), failed.tenantId(), attempt.sourceAppCode(), PrincipalType.SYS_USER,
                            failed.requestedBy(), null, eventTraceId)
                            : ReportingEventContexts.from(context),
                    ReportingEventPayloads.exportFailed(failed, failed.errorCode(), eventTraceId));
            return WorkerResult.failed(running.id(), code);
        } catch (ReportingRuntimeException exception) {
            if (exception.getErrorCode() == ReportingErrorCode.OPTIMISTIC_LOCK) {
                return WorkerResult.failure(running.id(), EXPORT_NOT_READY, true);
            }
            throw exception;
        }
    }

    private static String stableCode(ReportingRuntimeException exception) {
        if (exception.getErrorCode() == ReportingErrorCode.SECURITY_CONTEXT_CHANGE) {
            return "REPORT_SECURITY_CONTEXT_CHANGED";
        }
        return exception.getExternalCode();
    }

    private static void requireTrustedContext(
            SecurityContext context,
            Long principalId,
            Long tenantId,
            Long sourceAppId,
            String sourceAppCode
    ) {
        if (context == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(context.actor().actorId(), principalId)
                || !Objects.equals(context.tenantId(), tenantId)
                || !Objects.equals(context.appId(), sourceAppId)
                || !Objects.equals(context.appCode(), sourceAppCode)) {
            throw new IllegalStateException("REPORT_EXECUTION_CONTEXT_MISMATCH");
        }
    }

    private static <T> T withContext(SecurityContext context, Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext().orElse(null);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                SecurityContextHolder.clear();
            } else {
                SecurityContextHolder.setContext(previous);
            }
        }
    }

    public record WorkerResult(
            Long exportId,
            ReportExportStatus status,
            String fileCode,
            String errorCode,
            boolean retryable
    ) {
        public WorkerResult {
            if (exportId == null || exportId <= 0) {
                throw new IllegalArgumentException("exportId is required");
            }
        }

        public static WorkerResult success(Long exportId, String fileCode) {
            return new WorkerResult(exportId, ReportExportStatus.SUCCEEDED,
                    Objects.requireNonNull(fileCode, "fileCode"), null, false);
        }

        public static WorkerResult failed(Long exportId, String errorCode) {
            return new WorkerResult(exportId, ReportExportStatus.FAILED, null,
                    Objects.requireNonNull(errorCode, "errorCode"), false);
        }

        public static WorkerResult failure(Long exportId, String errorCode, boolean retryable) {
            return new WorkerResult(exportId, null, null,
                    Objects.requireNonNull(errorCode, "errorCode"), retryable);
        }

        public boolean succeeded() {
            return status == ReportExportStatus.SUCCEEDED;
        }
    }
}
