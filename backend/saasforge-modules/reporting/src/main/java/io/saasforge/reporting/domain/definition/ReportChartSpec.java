package io.saasforge.reporting.domain.definition;
import java.util.List;
import java.util.Objects;
public record ReportChartSpec(String tableSlotKey, String dimensionColumnKey, List<String> measureColumnKeys) {
    public ReportChartSpec { ReportDefinitionContract.requireKey(tableSlotKey, "tableSlotKey"); ReportDefinitionContract.requireKey(dimensionColumnKey, "dimensionColumnKey"); measureColumnKeys = List.copyOf(Objects.requireNonNull(measureColumnKeys, "measureColumnKeys")); if (measureColumnKeys.isEmpty()) throw new IllegalArgumentException("chart requires measureColumnKeys"); measureColumnKeys.forEach(key -> ReportDefinitionContract.requireKey(key, "measureColumnKey")); }
}
