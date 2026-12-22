package io.saasforge.reporting.application.business;

import io.saasforge.reporting.domain.business.ReportBusinessReference;

import java.util.Objects;

/** A business-owned persisted association, returned only after current viewer authorization. */
public record ReportBusinessSnapshotBinding(ReportBusinessReference reference, Long sourceAppId,
                                            Long tenantId, Long snapshotId, io.saasforge.reporting.domain.export.ReportExportAnnotation annotation) {
    public ReportBusinessSnapshotBinding(ReportBusinessReference reference, Long sourceAppId, Long tenantId, Long snapshotId) {
        this(reference, sourceAppId, tenantId, snapshotId, null);
    }
    public ReportBusinessSnapshotBinding {
        Objects.requireNonNull(reference, "reference");
        ReportBusinessReference.requireId(sourceAppId, "sourceAppId");
        ReportBusinessReference.requireId(tenantId, "tenantId");
        ReportBusinessReference.requireId(snapshotId, "snapshotId");
    }
}
