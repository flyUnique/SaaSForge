package io.saasforge.reporting.application.management;

import io.saasforge.reporting.domain.export.ReportExportStatus;

import java.time.Instant;

public record ReportSnapshotPageQuery(
        Long reportDefinitionId,
        Long reportVersionId,
        Boolean shared,
        ReportExportStatus exportStatus,
        Instant createdFrom,
        Instant createdTo,
        int offset,
        int limit,
        Long sourceAppId
) {
    public ReportSnapshotPageQuery(Long reportDefinitionId, Long reportVersionId, Boolean shared,
                                   ReportExportStatus exportStatus, Instant createdFrom, Instant createdTo,
                                   int offset, int limit) {
        this(reportDefinitionId, reportVersionId, shared, exportStatus, createdFrom, createdTo, offset, limit, null);
    }

    public ReportSnapshotPageQuery {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("invalid snapshot page");
        }
    }

    public ReportSnapshotPageQuery withSourceAppId(Long sourceAppId) {
        return new ReportSnapshotPageQuery(reportDefinitionId, reportVersionId, shared, exportStatus, createdFrom, createdTo,
                offset, limit, sourceAppId);
    }
}
