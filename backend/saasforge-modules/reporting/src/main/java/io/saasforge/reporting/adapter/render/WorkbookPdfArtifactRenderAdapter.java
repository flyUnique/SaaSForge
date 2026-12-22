package io.saasforge.reporting.adapter.render;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.reporting.application.export.RenderArtifactRequest;
import io.saasforge.reporting.application.export.RenderArtifactResult;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Called after the export worker has reauthorized its persisted business or personal binding. */
public final class WorkbookPdfArtifactRenderAdapter implements ReportArtifactRenderPort {
    private final ReportResultSnapshotRepository snapshots;
    private final ReportVersionRepository versions;
    private final ReportWorkbookXlsxAssembler projection;
    public WorkbookPdfArtifactRenderAdapter(ReportResultSnapshotRepository snapshots, ReportVersionRepository versions,
                                            ReportWorkbookXlsxAssembler projection) {
        this.snapshots = Objects.requireNonNull(snapshots);
        this.versions = Objects.requireNonNull(versions);
        this.projection = Objects.requireNonNull(projection);
    }
    @Override public boolean supports(ReportViewType viewType, ReportExportFormat format) {
        return viewType == ReportViewType.WORKBOOK && format == ReportExportFormat.PDF;
    }
    @Override public RenderArtifactResult render(RenderArtifactRequest request) {
        return renderAuthorized(request, null);
    }

    @Override public RenderArtifactResult renderAuthorized(RenderArtifactRequest request, ReportSnapshotPayload payload) {
        if (!supports(request.viewType(), request.format())) throw new IllegalArgumentException("unsupported workbook artifact format");
        var snapshot = snapshots.findById(request.sourceAppId(), request.tenantId(), request.snapshotId()).orElseThrow();
        if (!snapshot.reportVersionId().equals(request.reportVersionId())) throw new IllegalArgumentException("artifact snapshot version mismatch");
        var version = versions.findForRuntime(request.sourceAppId(), request.reportVersionId()).orElseThrow();
        if (!version.reportDefinitionId().equals(snapshot.reportDefinitionId())) throw new IllegalArgumentException("artifact definition mismatch");
        var workbook = payload == null ? projection.assemble(version.payload(), snapshot, request.annotation())
                : projection.assembleFromPayload(version.payload(), snapshot, payload, request.annotation());
        String sourceIdentity = snapshot.id() + ":" + snapshot.payloadDigest() + ":" + request.annotation();
        String documentDigest = Sha256Digests.bytes(sourceIdentity.getBytes(StandardCharsets.UTF_8));
        long documentIdSeed = Long.parseUnsignedLong(documentDigest, 0, 16, 16);
        byte[] bytes = new WorkbookPdfDocument().write(workbook, documentIdSeed);
        return new RenderArtifactResult(bytes, "application/pdf", Sha256Digests.bytes(bytes));
    }
}
