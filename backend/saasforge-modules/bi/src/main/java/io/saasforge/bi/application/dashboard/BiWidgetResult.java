package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.chart.BiChartData;

import java.time.Instant;
import java.util.Objects;

public record BiWidgetResult(
        String widgetKey,
        BiWidgetStatus status,
        String errorCode,
        String message,
        BiChartData data,
        boolean cacheHit,
        Instant refreshedAt
) {

    public BiWidgetResult {
        Objects.requireNonNull(widgetKey, "widgetKey");
        Objects.requireNonNull(status, "status");
        if (status == BiWidgetStatus.SUCCESS || status == BiWidgetStatus.EMPTY) {
            Objects.requireNonNull(data, "data");
        }
        if (status == BiWidgetStatus.ERROR || status == BiWidgetStatus.WAITING_INPUT) {
            Objects.requireNonNull(errorCode, "errorCode");
        }
    }

    public static BiWidgetResult waiting(String widgetKey, String code, Instant at) {
        return new BiWidgetResult(widgetKey, BiWidgetStatus.WAITING_INPUT,
                code, null, null, false, at);
    }

    public static BiWidgetResult error(String widgetKey, String code, String message, Instant at) {
        return new BiWidgetResult(widgetKey, BiWidgetStatus.ERROR,
                code, message, null, false, at);
    }

    public static BiWidgetResult success(
            String widgetKey,
            BiChartData data,
            boolean cacheHit,
            Instant refreshedAt
    ) {
        BiWidgetStatus status = dataEmpty(data) ? BiWidgetStatus.EMPTY : BiWidgetStatus.SUCCESS;
        return new BiWidgetResult(widgetKey, status, null, null, data, cacheHit, refreshedAt);
    }

    private static boolean dataEmpty(BiChartData data) {
        return data.rows().isEmpty()
                && data.categories().isEmpty()
                && data.series().isEmpty()
                && data.metrics().isEmpty();
    }
}
