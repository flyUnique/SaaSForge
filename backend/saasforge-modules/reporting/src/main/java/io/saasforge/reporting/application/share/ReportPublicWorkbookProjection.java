package io.saasforge.reporting.application.share;

import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportWorkbook;

import java.util.List;
import java.util.Objects;

/**
 * Explicit public allow-list for a shared workbook snapshot definition.
 */
public record ReportPublicWorkbookProjection(
        String title,
        ReportWorkbook workbook,
        List<ReportResultSlot> resultSlots
) {
    public ReportPublicWorkbookProjection {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title is required");
        }
        workbook = Objects.requireNonNull(workbook, "workbook");
        resultSlots = List.copyOf(Objects.requireNonNull(resultSlots, "resultSlots"));
    }
}
