package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportCellRangeSlotValue(
        String startCellKey,
        String endCellKey,
        Map<String, ReportScalar> values
) {
    public ReportCellRangeSlotValue {
        startCellKey = Objects.requireNonNull(startCellKey, "startCellKey");
        endCellKey = Objects.requireNonNull(endCellKey, "endCellKey");
        values = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values, "values")));
    }
}
