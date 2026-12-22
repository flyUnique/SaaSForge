package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportRepeatRowResult(
        int rowIndex,
        ReportScalar rowKey,
        Map<String, ReportScalar> sourceValues,
        Map<String, ReportScalar> calculatedCells,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReportScalar groupValue
) {
    public ReportRepeatRowResult(int rowIndex, ReportScalar rowKey, Map<String, ReportScalar> sourceValues,
                                 Map<String, ReportScalar> calculatedCells) {
        this(rowIndex, rowKey, sourceValues, calculatedCells, null);
    }

    public ReportRepeatRowResult {
        if (rowIndex < 0) {
            throw new IllegalArgumentException("rowIndex must not be negative");
        }
        rowKey = Objects.requireNonNull(rowKey, "rowKey");
        sourceValues = immutableOrderedMap(sourceValues, "sourceValues");
        calculatedCells = immutableOrderedMap(calculatedCells, "calculatedCells");
    }

    private static Map<String, ReportScalar> immutableOrderedMap(Map<String, ReportScalar> values, String name) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values, name)));
    }
}
