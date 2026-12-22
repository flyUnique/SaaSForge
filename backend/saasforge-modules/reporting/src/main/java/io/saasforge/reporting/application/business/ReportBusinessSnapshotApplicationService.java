package io.saasforge.reporting.application.business;

import io.saasforge.reporting.domain.business.ReportBusinessReference;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportBusinessSnapshotAccessPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.share.ReportPublicWorkbookProjection;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;

/** Read-only business extension for authenticated SYS_USER sessions; personal snapshot authorization is unchanged. */
public final class ReportBusinessSnapshotApplicationService {

    private final ReportBusinessSnapshotAccessPort access;
    private final ReportResultSnapshotRepository snapshots;
    private final ReportExecutionRepository executions;
    private final ReportSnapshotApplicationService viewer;
    private final ReportSnapshotStore store;
    private final ReportVersionRepository versions;

    public ReportBusinessSnapshotApplicationService(ReportBusinessSnapshotAccessPort access,
            ReportResultSnapshotRepository snapshots, ReportExecutionRepository executions,
            ReportSnapshotApplicationService viewer, ReportSnapshotStore store, ReportVersionRepository versions) {
        this.access = Objects.requireNonNull(access, "access");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.viewer = Objects.requireNonNull(viewer, "viewer");
        this.store = Objects.requireNonNull(store, "store");
        this.versions = Objects.requireNonNull(versions, "versions");
    }

    public ReportBusinessSnapshotView getForViewer(
            SecurityContext context, ReportBusinessReference reference) {
        ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized = authorize(context, reference, null);
        ReportSnapshotApplicationService.ViewerResult result = viewer.getLightweightForViewer(authorized);
        var definition = versions.findForRuntime(context.appId(), authorized.snapshot().reportVersionId())
                .orElseThrow(ReportBusinessSnapshotApplicationService::notFound).payload();
        ReportPublicWorkbookProjection workbook = definition.presentation().viewType() == ReportViewType.WORKBOOK
                ? new ReportPublicWorkbookProjection(definition.title(), definition.workbook(), definition.resultSlots())
                : null;
        return new ReportBusinessSnapshotView(presentationSnapshot(result.rendererSnapshot()),
                result.snapshotResult().payload().regionResults(), workbook);
    }

    public ReportSlotPage pageTableSlot(SecurityContext context, ReportBusinessReference reference,
                                       Long snapshotId, String slotKey, int pageNo, int pageSize) {
        requireSnapshotId(snapshotId);
        return store.pageTable(authorize(context, reference, snapshotId).snapshot(), slotKey, pageNo, pageSize);
    }

    public ReportRegionPage pageRegion(SecurityContext context, ReportBusinessReference reference,
                                      Long snapshotId, String regionKey, int pageNo, int pageSize) {
        requireSnapshotId(snapshotId);
        return store.pageRegion(authorize(context, reference, snapshotId).snapshot(), regionKey, pageNo, pageSize);
    }

    private static ReportRendererSnapshotView presentationSnapshot(ReportRendererSnapshotView source) {
        ReportRendererSnapshotView.Manifest manifest = source.manifest();
        ReportRendererSnapshotView.Manifest safeManifest = new ReportRendererSnapshotView.Manifest(
                manifest.schemaVersion(), manifest.executionId(), manifest.reportDefinitionId(), manifest.reportVersionId(),
                manifest.definitionContentDigest(), manifest.compiledPlanDigest(), manifest.compilerVersion(),
                manifest.executedAt(), manifest.zoneId(), manifest.locale(), Map.of(),
                manifest.slotSchemas(), manifest.repeatRegionRowCounts(), manifest.externalPayloads(),
                null, null, manifest.encodedPayloadBytes());
        return new ReportRendererSnapshotView(source.snapshotId(), source.reportDefinitionId(), source.reportVersionId(),
                source.presentation(), safeManifest, source.cellValues(), source.inlineSlots(), source.locale(),
                source.zoneId(), source.createdAt());
    }

    public ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorizeExport(SecurityContext context, ReportBusinessReference reference, Long snapshotId) {
        requireSnapshotId(snapshotId);
        return authorize(context, reference, snapshotId, true, false);
    }

    public io.saasforge.reporting.domain.export.ReportExportAnnotation exportAnnotation(SecurityContext context, ReportBusinessReference reference, Long snapshotId) {
        authorizeExport(context, reference, snapshotId);
        var binding = access.authorizeExport(context, reference).orElseThrow(ReportBusinessSnapshotApplicationService::notFound);
        if (!binding.reference().equals(reference) || !binding.sourceAppId().equals(context.appId())
                || !binding.tenantId().equals(context.tenantId()) || !binding.snapshotId().equals(snapshotId)) throw notFound();
        return binding.annotation();
    }

    /** Only for internal workers after current IAM context reload; not an HTTP entry point. */
    public ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorizeBackgroundExport(SecurityContext context, ReportBusinessReference reference, Long snapshotId) {
        requireSnapshotId(snapshotId);
        return authorize(context, reference, snapshotId, true, true);
    }

    private ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorize(SecurityContext context, ReportBusinessReference reference, Long snapshotId) {
        return authorize(context, reference, snapshotId, false, false);
    }

    private ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorize(
            SecurityContext context, ReportBusinessReference reference, Long expectedSnapshotId, boolean export, boolean background) {
        return authorizeBinding(context, reference, expectedSnapshotId, export, background);
    }

    private ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorizeBinding(
            SecurityContext context, ReportBusinessReference reference, Long expectedSnapshotId, boolean export, boolean background) {
        requireTrustedContext(context, background);
        Objects.requireNonNull(reference, "reference");
        ReportBusinessSnapshotBinding binding = (export ? access.authorizeExport(context, reference) : access.authorizeView(context, reference))
                .orElseThrow(ReportBusinessSnapshotApplicationService::forbidden);
        if (!reference.equals(binding.reference())
                || !context.appId().equals(binding.sourceAppId())
                || !context.tenantId().equals(binding.tenantId())
                || expectedSnapshotId != null && !expectedSnapshotId.equals(binding.snapshotId())) {
            throw forbidden();
        }
        ReportResultSnapshot snapshot = snapshots.findById(context.appId(), context.tenantId(), binding.snapshotId())
                .orElseThrow(ReportBusinessSnapshotApplicationService::notFound);
        if (!binding.snapshotId().equals(snapshot.id())
                || !context.appId().equals(snapshot.sourceAppId())
                || !context.tenantId().equals(snapshot.tenantId())) {
            throw forbidden();
        }
        ReportExecution execution = executions.findById(context.appId(), context.tenantId(), snapshot.executionId())
                .orElseThrow(ReportBusinessSnapshotApplicationService::notFound);
        if (execution.status() != ReportExecutionStatus.SUCCEEDED
                || !context.appId().equals(execution.sourceAppId())
                || !context.tenantId().equals(execution.tenantId())
                || !snapshot.executionId().equals(execution.id())
                || !snapshot.id().equals(execution.snapshotId())
                || !snapshot.reportDefinitionId().equals(execution.reportDefinitionId())
                || !snapshot.reportVersionId().equals(execution.reportVersionId())
                || !snapshot.manifest().parameterDigest().equals(execution.parameterDigest())
                || !snapshot.manifest().dataScopeDigest().equals(execution.dataScopeDigest())
                || !snapshot.manifest().securityDigest().equals(execution.securityDigest())) {
            throw forbidden();
        }
        // Current business data permission is checked by the port; execution-user digests remain immutable facts.
        return new ReportSnapshotAccessAuthorizer.AuthorizedSnapshot(snapshot, execution);
    }

    private static void requireTrustedContext(SecurityContext context, boolean background) {
        if (context == null || context.authMethod() != AuthenticationMethod.BEARER
                || !background && (context.sessionId() == null || context.sessionId() <= 0)
                || context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || context.actor() == null
                || context.actor().actorId() == null || context.actor().actorId() <= 0
                || context.actor().actorType() != PrincipalType.SYS_USER) {
            throw forbidden();
        }
    }

    private static void requireSnapshotId(Long snapshotId) {
        if (snapshotId == null || snapshotId <= 0) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_INVALID_REQUEST");
        }
    }

    private static ReportingRuntimeException notFound() {
        return new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
    }

    private static ReportingRuntimeException forbidden() {
        return new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
    }
}
