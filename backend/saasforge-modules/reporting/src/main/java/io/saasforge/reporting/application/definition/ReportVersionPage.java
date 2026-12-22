package io.saasforge.reporting.application.definition;

import io.saasforge.reporting.domain.definition.ReportVersion;

import java.util.List;

public record ReportVersionPage(List<ReportVersion> items, long total, int offset, int limit) {

    public ReportVersionPage {
        items = List.copyOf(items);
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("invalid page");
    }
}
