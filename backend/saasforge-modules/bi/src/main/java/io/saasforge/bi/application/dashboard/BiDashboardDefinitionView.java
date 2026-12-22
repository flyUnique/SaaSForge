package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BiDashboardDefinitionView(
        Long dashboardId,
        String dashboardCode,
        String dashboardName,
        Long dashboardVersionId,
        int revisionNo,
        String title,
        boolean isDefault,
        int displayOrder,
        int gridColumns,
        int rowHeight,
        int gridGap,
        BiDashboardRendererSpec rendererSpec,
        List<BiDashboardWidget> widgets,
        List<BiDashboardFilter> filters,
        List<BiDashboardFilterBinding> filterBindings,
        Map<String, BiDashboardChartView> chartsByWidgetKey
) {

    public BiDashboardDefinitionView(
            Long dashboardId,
            String dashboardCode,
            String dashboardName,
            Long dashboardVersionId,
            int revisionNo,
            String title,
            boolean isDefault,
            int displayOrder,
            int gridColumns,
            int rowHeight,
            int gridGap,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings,
            Map<String, BiDashboardChartView> chartsByWidgetKey
    ) {
        this(dashboardId, dashboardCode, dashboardName, dashboardVersionId,
                revisionNo, title, isDefault, displayOrder, gridColumns, rowHeight,
                gridGap, BiDashboardRendererSpec.grid(), widgets, filters,
                filterBindings, chartsByWidgetKey);
    }

    public BiDashboardDefinitionView {
        Objects.requireNonNull(dashboardId, "dashboardId");
        Objects.requireNonNull(dashboardCode, "dashboardCode");
        Objects.requireNonNull(dashboardName, "dashboardName");
        Objects.requireNonNull(dashboardVersionId, "dashboardVersionId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(rendererSpec, "rendererSpec");
        widgets = List.copyOf(Objects.requireNonNull(widgets, "widgets"));
        filters = List.copyOf(Objects.requireNonNull(filters, "filters"));
        filterBindings = List.copyOf(Objects.requireNonNull(filterBindings, "filterBindings"));
        chartsByWidgetKey = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(chartsByWidgetKey, "chartsByWidgetKey")));
    }

    public static BiDashboardDefinitionView of(
            BiDashboard dashboard,
            BiDashboardVersion version,
            Map<String, BiDashboardChartView> chartsByWidgetKey
    ) {
        return new BiDashboardDefinitionView(
                dashboard.id(), dashboard.code(), dashboard.name(),
                version.versionId(), version.revisionNo(), version.title(),
                dashboard.isDefault(), dashboard.displayOrder(),
                version.gridColumns(), version.rowHeight(), version.gridGap(),
                version.rendererSpec(), version.widgets(), version.filters(),
                version.filterBindings(), chartsByWidgetKey);
    }
}
