package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;

import java.util.Objects;

public record BiDashboardChartView(
        Long chartId,
        Long chartVersionId,
        String chartCode,
        String chartName,
        BiChartType chartType,
        BiChartStyle style
) {

    public BiDashboardChartView {
        Objects.requireNonNull(chartId, "chartId");
        Objects.requireNonNull(chartVersionId, "chartVersionId");
        Objects.requireNonNull(chartCode, "chartCode");
        Objects.requireNonNull(chartName, "chartName");
        Objects.requireNonNull(chartType, "chartType");
        Objects.requireNonNull(style, "style");
    }

    static BiDashboardChartView of(BiChart chart, BiChartVersion version) {
        return new BiDashboardChartView(
                chart.id(), version.versionId(), chart.code(), chart.name(),
                version.chartType(), version.style());
    }
}
