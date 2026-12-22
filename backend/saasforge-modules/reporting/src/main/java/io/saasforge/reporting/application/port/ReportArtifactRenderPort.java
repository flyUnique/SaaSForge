package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.export.RenderArtifactRequest;
import io.saasforge.reporting.application.export.RenderArtifactResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;

public interface ReportArtifactRenderPort {
    default boolean supports(io.saasforge.reporting.domain.definition.ReportViewType viewType,
                             io.saasforge.reporting.domain.export.ReportExportFormat format) { return true; }
    RenderArtifactResult render(RenderArtifactRequest request);

    default RenderArtifactResult renderAuthorized(RenderArtifactRequest request, ReportSnapshotPayload payload) {
        return render(request);
    }
}
