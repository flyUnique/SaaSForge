package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.share.ReportPublicWorkbookProjection;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;

public final class ReportSnapshotApplicationService {

    private final ReportSnapshotAccessAuthorizer authorizer;
    private final ReportSnapshotStore snapshotStore;
    private final ReportVersionRepository versions;

    public ReportSnapshotApplicationService(ReportAccessPolicy accessPolicy,
                                            ReportExecutionRepository executions,
                                            ReportResultSnapshotRepository snapshots,
                                            ReportVersionRepository versions,
                                            ReportSnapshotStore snapshotStore,
                                            ReportSecurityDigests digests) {
        this(new ReportSnapshotAccessAuthorizer(accessPolicy, executions, snapshots, digests),
                versions, snapshotStore);
    }

    public ReportSnapshotApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportVersionRepository versions,
            ReportSnapshotStore snapshotStore
    ) {
        this.authorizer = Objects.requireNonNull(authorizer, "authorizer");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.snapshotStore = Objects.requireNonNull(snapshotStore, "snapshotStore");

    }

    public ReportResultSnapshot get(SecurityContext context, Long snapshotId) {
        return getAuthorized(context, snapshotId, false);
    }

    /** Internal execution orchestration: same owner and security digests, without granting definition management access. */
    public SnapshotResult getExecutionResult(SecurityContext context, Long snapshotId) {
        var snapshot = getAuthorized(context, snapshotId, true);
        return new SnapshotResult(snapshot, snapshotStore.readPayload(snapshot));
    }

    private ReportResultSnapshot getAuthorized(SecurityContext context, Long snapshotId, boolean executionResult) {
        Long requiredSnapshotId = requiredId(snapshotId);
        ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized =
                    executionResult ? authorizer.authorizeExecutionResult(context, requiredSnapshotId)
                            : authorizer.authorizeView(context, requiredSnapshotId);
        ReportResultSnapshot snapshot = authorized.snapshot();
        ReportExecution execution = authorized.execution();
        return snapshot;
    }

    public ReportSnapshotManifest getManifest(SecurityContext context, Long snapshotId) {
        return get(context, snapshotId).manifest();
    }

    public ReportSnapshotPayload getPayload(SecurityContext context, Long snapshotId) {
        return getWithPayload(context, snapshotId).payload();
    }

    public SnapshotResult getWithPayload(SecurityContext context, Long snapshotId) {
        ReportResultSnapshot snapshot = get(context, snapshotId);
        return new SnapshotResult(snapshot, snapshotStore.readPayload(snapshot));
    }

    public ReportSlotPage pageTableSlot(SecurityContext context, Long snapshotId, String slotKey,
                                        int pageNo, int pageSize) {
        return snapshotStore.pageTable(get(context, snapshotId), slotKey, pageNo, pageSize);
    }

    public ReportRendererSnapshotView getForRenderer(SecurityContext context, Long snapshotId) {
        return getForViewer(context, snapshotId).rendererSnapshot();
    }

    public ViewerResult getForViewer(SecurityContext context, Long snapshotId) {
        return viewerResult(getWithPayload(context, snapshotId));
    }

    public ViewerResult getLightweightForViewer(SecurityContext context, Long snapshotId) {
        ReportResultSnapshot snapshot = get(context, snapshotId);
        return viewerResult(new SnapshotResult(snapshot, snapshotStore.readViewerPayload(snapshot)));
    }

    public ViewerResult getLightweightForViewer(ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized) {
        Objects.requireNonNull(authorized, "authorized");
        ReportResultSnapshot snapshot = authorized.snapshot();
        return viewerResult(new SnapshotResult(snapshot, snapshotStore.readViewerPayload(snapshot)));
    }

    public ReportRegionPage pageRegion(SecurityContext context, Long snapshotId, String regionKey,
                                       int pageNo, int pageSize) {
        return snapshotStore.pageRegion(get(context, snapshotId), regionKey, pageNo, pageSize);
    }

    public ViewerResult getForViewer(ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized) {
        Objects.requireNonNull(authorized, "authorized");
        ReportResultSnapshot snapshot = authorized.snapshot();
        return viewerResult(new SnapshotResult(snapshot, snapshotStore.readPayload(snapshot)));
    }

    public ViewerResult getForExport(ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized, ReportExportAttempt attempt) {
        ReportResultSnapshot snapshot = authorized.snapshot();
        return viewerResult(new SnapshotResult(snapshot, snapshotStore.readExportPayload(snapshot, attempt)));
    }

    private ViewerResult viewerResult(SnapshotResult result) {
        ReportResultSnapshot snapshot = result.snapshot();
        ReportSnapshotPayload payload = result.payload();
        var version = versions.findForRuntime(snapshot.sourceAppId(), snapshot.reportVersionId())
                .orElseThrow(() -> new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND"));
        ReportSnapshotManifest manifest = snapshot.manifest();
        ReportRendererSnapshotView rendererSnapshot = new ReportRendererSnapshotView(
                snapshot.id(), snapshot.reportDefinitionId(), snapshot.reportVersionId(),
                version.payload().presentation(), rendererManifest(manifest),
                payload.cellValues(), payload.slotResults(), manifest.locale().toLanguageTag(), manifest.zoneId().getId(),
                snapshot.createdAt());
        var definition = version.payload();
        ReportPublicWorkbookProjection projection = definition.presentation().viewType() == ReportViewType.WORKBOOK
                ? new ReportPublicWorkbookProjection(definition.title(), definition.workbook(), definition.resultSlots())
                : null;
        return new ViewerResult(result, rendererSnapshot, projection);
    }

    private static ReportRendererSnapshotView.Manifest rendererManifest(ReportSnapshotManifest manifest) {
        return new ReportRendererSnapshotView.Manifest(
                manifest.schemaVersion(), manifest.executionId(), manifest.reportDefinitionId(), manifest.reportVersionId(),
                manifest.definitionContentDigest(), manifest.compiledPlanDigest(), manifest.compilerVersion(),
                manifest.executedAt(), manifest.zoneId().getId(), manifest.locale().toLanguageTag(),
                manifest.datasetExecutionStamps(), manifest.slotSchemas(), manifest.repeatRegionRowCounts(),
                manifest.externalPayloads().stream().map(ReportSnapshotApplicationService::rendererExternalPayload).toList(),
                null, null, manifest.encodedPayloadBytes());
    }

    private static ReportRendererSnapshotView.ExternalPayload rendererExternalPayload(
            ReportSnapshotExternalPayload payload
    ) {
        return new ReportRendererSnapshotView.ExternalPayload(
                payload.slotKey(), payload.kind().name(), null, payload.contentType(), payload.rowCount(),
                payload.byteSize(), payload.checksumSha256());
    }

    private static Long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST,
                    "REPORT_INVALID_REQUEST");
        }
        return value;
    }

    public record SnapshotResult(ReportResultSnapshot snapshot, ReportSnapshotPayload payload) {
        public SnapshotResult {
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(payload, "payload");
        }
    }

    public record ViewerResult(SnapshotResult snapshotResult, ReportRendererSnapshotView rendererSnapshot,
                               ReportPublicWorkbookProjection workbookProjection) {
        public ViewerResult(SnapshotResult snapshotResult, ReportRendererSnapshotView rendererSnapshot) {
            this(snapshotResult, rendererSnapshot, null);
        }

        public ViewerResult {
            Objects.requireNonNull(snapshotResult, "snapshotResult");
            Objects.requireNonNull(rendererSnapshot, "rendererSnapshot");
        }
    }

}
