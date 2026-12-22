package io.saasforge.reporting.application.management;

import java.time.Instant;
import java.util.List;

public record ReportSnapshotPage(List<Item> items, long total) {
    public ReportSnapshotPage {
        items = List.copyOf(items);
    }

    public record Item(Long id, Long executionId, Long reportDefinitionId, String reportCode, String reportName,
                       Long reportVersionId, Integer reportRevisionNo, String reportVersionStatus,
                       boolean shared, Instant createdAt, List<ExportItem> exports) {
        public Item(Long id, Long executionId, Long reportDefinitionId, String reportCode, String reportName,
                    Long reportVersionId, Integer reportRevisionNo, String reportVersionStatus,
                    boolean shared, Instant createdAt) {
            this(id, executionId, reportDefinitionId, reportCode, reportName, reportVersionId, reportRevisionNo,
                    reportVersionStatus, shared, createdAt, List.of());
        }

        public Item {
            exports = List.copyOf(exports);
        }
    }

    public record ExportItem(Long id, String format, String status, Instant createdAt, Instant finishedAt) {
    }
}
