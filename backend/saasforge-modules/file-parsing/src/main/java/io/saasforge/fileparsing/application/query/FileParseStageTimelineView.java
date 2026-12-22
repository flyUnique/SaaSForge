package io.saasforge.fileparsing.application.query;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseStageTimelineView(
        Long receiptId,
        String stageCode,
        int stageOrder,
        String processorCode,
        String processorVersion,
        int stageAttempt,
        int jobAttempt,
        String executionTarget,
        String invocationCode,
        String status,
        String errorCode,
        boolean retryable,
        Instant callbackDeadline,
        Instant createdAt,
        Instant dispatchedAt,
        Instant completedAt,
        Map<String, Object> safeMetrics,
        long durationMs
) {

    public FileParseStageTimelineView(
            Long receiptId,
            String stageCode,
            int stageOrder,
            String processorCode,
            String processorVersion,
            int stageAttempt,
            int jobAttempt,
            String executionTarget,
            String invocationCode,
            String status,
            String errorCode,
            boolean retryable,
            Instant callbackDeadline,
            Instant createdAt,
            Instant dispatchedAt,
            Instant completedAt,
            Map<String, Object> safeMetrics
    ) {
        this(receiptId, stageCode, stageOrder, processorCode, processorVersion, stageAttempt, jobAttempt,
                executionTarget, invocationCode, status, errorCode, retryable, callbackDeadline, createdAt,
                dispatchedAt, completedAt, safeMetrics, 0);
    }

    public FileParseStageTimelineView {
        receiptId = Objects.requireNonNull(receiptId, "receiptId must not be null");
        stageCode = requireText(stageCode, "stageCode");
        processorCode = requireText(processorCode, "processorCode");
        processorVersion = requireText(processorVersion, "processorVersion");
        executionTarget = requireText(executionTarget, "executionTarget");
        status = requireText(status, "status");
        safeMetrics = safeMetrics == null ? Map.of() : Map.copyOf(safeMetrics);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
