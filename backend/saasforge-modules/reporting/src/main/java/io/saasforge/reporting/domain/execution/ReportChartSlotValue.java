package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.definition.ReportChartSpec;

import java.util.Objects;

public record ReportChartSlotValue(ReportChartSpec chartSpec, Object tableValue) {
    public ReportChartSlotValue {
        chartSpec = Objects.requireNonNull(chartSpec, "chartSpec");
        tableValue = Objects.requireNonNull(tableValue, "tableValue");
        if (tableValue instanceof ReportNodeValue) {
            throw new IllegalArgumentException("chart slot value must not expose internal node values");
        }
    }
}
