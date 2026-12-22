package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.List;
import java.util.Objects;

public record BiRuntimeLogEntry(
        String traceId,
        Long appId,
        Long tenantId,
        Long principalId,
        Long dashboardVersionId,
        List<Long> chartVersionIds,
        List<Long> datasetVersionIds,
        List<Long> queryVersionIds,
        int widgetCount,
        int datasetCount,
        int resultRowCount,
        long durationMs,
        BiMetrics.CacheOutcome cacheOutcome,
        BiMetrics.ErrorClass errorClass
) {

    public BiRuntimeLogEntry {
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(tenantId, "tenantId");
        BiContractSupport.requirePositive(principalId, "principalId");
        BiContractSupport.requirePositive(dashboardVersionId, "dashboardVersionId");
        chartVersionIds = immutableIds(chartVersionIds, "chartVersionIds");
        datasetVersionIds = immutableIds(datasetVersionIds, "datasetVersionIds");
        queryVersionIds = immutableIds(queryVersionIds, "queryVersionIds");
        BiContractSupport.requireNonNegative(widgetCount, "widgetCount");
        BiContractSupport.requireNonNegative(datasetCount, "datasetCount");
        BiContractSupport.requireNonNegative(resultRowCount, "resultRowCount");
        BiContractSupport.requireNonNegative(durationMs, "durationMs");
        Objects.requireNonNull(cacheOutcome, "cacheOutcome");
        Objects.requireNonNull(errorClass, "errorClass");
    }

    private static List<Long> immutableIds(List<Long> values, String name) {
        List<Long> copy = List.copyOf(Objects.requireNonNull(values, name));
        copy.forEach(value -> BiContractSupport.requirePositive(value, name + " element"));
        return copy;
    }
}
