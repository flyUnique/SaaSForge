package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BiDashboardQueryPlan(
        BiDashboardVersion dashboardVersion,
        Map<String, BiDashboardWidget> widgetsByKey,
        Map<String, BiDashboardFilter> filtersByKey,
        List<BiDatasetPlan> datasetPlans,
        Map<String, String> waitingWidgets,
        Map<String, String> errorWidgets
) {

    public BiDashboardQueryPlan {
        Objects.requireNonNull(dashboardVersion, "dashboardVersion");
        widgetsByKey = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(widgetsByKey, "widgetsByKey")));
        filtersByKey = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(filtersByKey, "filtersByKey")));
        datasetPlans = List.copyOf(Objects.requireNonNull(datasetPlans, "datasetPlans"));
        waitingWidgets = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(waitingWidgets, "waitingWidgets")));
        errorWidgets = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(errorWidgets, "errorWidgets")));
    }
}
