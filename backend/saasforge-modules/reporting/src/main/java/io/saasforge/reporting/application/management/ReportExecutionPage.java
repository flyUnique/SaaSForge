package io.saasforge.reporting.application.management;

import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;

import java.time.Instant;
import java.util.List;

public record ReportExecutionPage(List<Item> items, long total) {
    public ReportExecutionPage {
        items = List.copyOf(items);
    }

    public record Item(Long id, Long reportDefinitionId, String reportCode, String reportName,
                       Long reportVersionId, Long asyncJobId, Long requestedBy, String requesterUsername,
                       String requesterDisplayName, ReportTriggerType triggerType, ReportExecutionStatus status,
                       String errorCode, String errorMessage, Instant submittedAt, Instant startedAt,
                       Instant finishedAt, Long snapshotId, Long versionNo) {
    }
}
