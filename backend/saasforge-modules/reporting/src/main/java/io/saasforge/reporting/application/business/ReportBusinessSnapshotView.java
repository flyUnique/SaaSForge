package io.saasforge.reporting.application.business;

import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.share.ReportPublicWorkbookProjection;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;

import java.util.Map;
import java.util.Objects;

/**
 * Safe presentation data; workbookProjection is absent for CUSTOM presentations.
 * Business web adapters still map IDs and scalars to the standard API DTO contract.
 */
public record ReportBusinessSnapshotView(ReportRendererSnapshotView snapshot,
                                         Map<String, ReportRepeatRegionResult> regionResults,
                                         ReportPublicWorkbookProjection workbookProjection) {
    public ReportBusinessSnapshotView {
        Objects.requireNonNull(snapshot, "snapshot");
        regionResults = Map.copyOf(Objects.requireNonNull(regionResults, "regionResults"));
    }
}
