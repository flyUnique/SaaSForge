package io.saasforge.bi.application.dashboard;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record BiDashboardQueryResult(
        Long dashboardVersionId,
        int revisionNo,
        List<BiWidgetResult> widgets,
        Instant requestedAt,
        Instant completedAt,
        String traceId
) {

    public BiDashboardQueryResult {
        Objects.requireNonNull(dashboardVersionId, "dashboardVersionId");
        widgets = List.copyOf(Objects.requireNonNull(widgets, "widgets"));
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(completedAt, "completedAt");
        if (completedAt.isBefore(requestedAt)) {
            throw new IllegalArgumentException("completedAt must not precede requestedAt");
        }
    }

    public BiWidgetResult widget(String key) {
        return widgets.stream()
                .filter(widget -> widget.widgetKey().equals(key))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("widget is not present"));
    }
}
