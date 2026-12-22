package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record BiDashboardQueryCommand(
        String dashboardCode,
        Integer expectedRevision,
        Map<String, BiFilterValue> filters,
        Set<String> widgetKeys,
        boolean forceRefresh
) {

    private static final int MAX_FILTER_KEYS = 20;
    private static final int MAX_WIDGET_KEYS = 50;

    public BiDashboardQueryCommand {
        BiContractSupport.requireCode(dashboardCode, "dashboardCode");
        if (expectedRevision != null && expectedRevision <= 0) {
            throw new IllegalArgumentException("expectedRevision must be positive");
        }
        LinkedHashMap<String, BiFilterValue> filterCopy = new LinkedHashMap<>();
        Objects.requireNonNull(filters, "filters").forEach((key, value) -> {
            BiContractSupport.requireText(key, "filter key");
            filterCopy.put(key, Objects.requireNonNull(value, "filter value"));
        });
        if (filterCopy.size() > MAX_FILTER_KEYS) {
            throw new IllegalArgumentException("filters must not exceed 20");
        }
        filters = Collections.unmodifiableMap(filterCopy);
        LinkedHashSet<String> widgetCopy = new LinkedHashSet<>();
        Objects.requireNonNull(widgetKeys, "widgetKeys").forEach(key -> {
            BiContractSupport.requireText(key, "widget key");
            widgetCopy.add(key);
        });
        if (widgetCopy.size() > MAX_WIDGET_KEYS) {
            throw new IllegalArgumentException("widgetKeys must not exceed 50");
        }
        widgetKeys = Collections.unmodifiableSet(widgetCopy);
    }
}
