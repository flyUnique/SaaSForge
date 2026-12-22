package io.saasforge.reporting.application.management;

import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;

import java.time.Instant;

public record ReportExecutionPageQuery(
        Long reportDefinitionId,
        ReportExecutionStatus status,
        ReportTriggerType triggerType,
        Instant createdFrom,
        Instant createdTo,
        Long requesterId,
        String traceId,
        int offset,
        int limit,
        Long sourceAppId
) {
    public ReportExecutionPageQuery(Long reportDefinitionId, ReportExecutionStatus status, ReportTriggerType triggerType,
                                    Instant createdFrom, Instant createdTo, Long requesterId, String traceId,
                                    int offset, int limit) {
        this(reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId, traceId, offset, limit, null);
    }

    public ReportExecutionPageQuery {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("invalid execution page");
        }
    }

    public ReportExecutionPageQuery withSourceAppId(Long sourceAppId) {
        return new ReportExecutionPageQuery(reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId,
                traceId, offset, limit, sourceAppId);
    }
}
