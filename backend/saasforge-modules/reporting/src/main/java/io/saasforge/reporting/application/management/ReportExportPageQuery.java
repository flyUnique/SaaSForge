package io.saasforge.reporting.application.management;

import io.saasforge.reporting.domain.export.ReportExportStatus;

public record ReportExportPageQuery(ReportExportStatus status, int offset, int limit, Long sourceAppId) {
    public ReportExportPageQuery(ReportExportStatus status, int offset, int limit) {
        this(status, offset, limit, null);
    }

    public ReportExportPageQuery {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("invalid export page");
    }

    public ReportExportPageQuery withSourceAppId(Long sourceAppId) {
        return new ReportExportPageQuery(status, offset, limit, sourceAppId);
    }
}
