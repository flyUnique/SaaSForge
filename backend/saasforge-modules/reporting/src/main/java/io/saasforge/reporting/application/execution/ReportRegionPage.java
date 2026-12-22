package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;

import java.util.List;
import java.util.Objects;

public record ReportRegionPage(List<ReportRepeatRowResult> items, long total, int pageNo, int pageSize) {
    public ReportRegionPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (total < 0) throw new IllegalArgumentException("total must not be negative");
        if (pageNo < 1) throw new IllegalArgumentException("pageNo must be positive");
        if (pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("pageSize must be between 1 and 100");
    }
}
