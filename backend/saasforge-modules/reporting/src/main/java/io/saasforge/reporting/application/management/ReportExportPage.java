package io.saasforge.reporting.application.management;

import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;

import java.time.Instant;
import java.util.List;

public record ReportExportPage(List<Item> items, long total) {
    public ReportExportPage { items = List.copyOf(items); }
    public record Item(Long id, Long snapshotId, ReportExportFormat format, ReportExportStatus status,
                       Long asyncJobId, Instant createdAt, Instant finishedAt, Long versionNo) { }
}
