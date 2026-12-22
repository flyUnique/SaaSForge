package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record FileParseStageDispatchResult(
        Long receiptId,
        FileParseStageReceiptStatus receiptStatus,
        boolean dispatched,
        Map<String, Object> safeMetrics
) {

    public FileParseStageDispatchResult {
        receiptId = Objects.requireNonNull(receiptId, "receiptId must not be null");
        receiptStatus = Objects.requireNonNull(receiptStatus, "receiptStatus must not be null");
        safeMetrics = Map.copyOf(Objects.requireNonNull(safeMetrics, "safeMetrics must not be null"));
    }

    public static FileParseStageDispatchResult dispatched(
            Long receiptId,
            FileParseStageReceiptStatus receiptStatus,
            Map<String, Object> safeMetrics
    ) {
        return new FileParseStageDispatchResult(receiptId, receiptStatus, true, safeMetrics);
    }

    public static FileParseStageDispatchResult skipped(
            Long receiptId,
            FileParseStageReceiptStatus receiptStatus
    ) {
        return new FileParseStageDispatchResult(receiptId, receiptStatus, false, Map.of());
    }

    public Map<String, Object> safeSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("receiptId", receiptId.toString());
        summary.put("receiptStatus", receiptStatus.name());
        summary.put("dispatched", dispatched);
        if (!safeMetrics.isEmpty()) {
            summary.put("safeMetrics", safeMetrics);
        }
        return Map.copyOf(summary);
    }
}
