package io.saasforge.bi.domain.dashboard;

import io.saasforge.bi.domain.version.BiContractSupport;

public record BiDashboardFilterBinding(
        String filterKey,
        String widgetKey,
        Long chartVersionId,
        Long dimensionVersionId,
        String queryParameterName
) {

    public BiDashboardFilterBinding {
        BiContractSupport.requireText(filterKey, "filterKey");
        if (filterKey.length() > 64) {
            throw new IllegalArgumentException("filterKey must not exceed 64 characters");
        }
        BiContractSupport.requireText(widgetKey, "widgetKey");
        if (widgetKey.length() > 64) {
            throw new IllegalArgumentException("widgetKey must not exceed 64 characters");
        }
        BiContractSupport.requirePositive(chartVersionId, "chartVersionId");
        if ((dimensionVersionId == null) == (queryParameterName == null)) {
            throw new IllegalArgumentException(
                    "filter binding requires exactly one target");
        }
        if (dimensionVersionId != null) {
            BiContractSupport.requirePositive(dimensionVersionId, "dimensionVersionId");
        }
        if (queryParameterName != null) {
            BiContractSupport.requireText(queryParameterName, "queryParameterName");
            if (queryParameterName.length() > 128) {
                throw new IllegalArgumentException(
                        "queryParameterName must not exceed 128 characters");
            }
        }
    }
}
