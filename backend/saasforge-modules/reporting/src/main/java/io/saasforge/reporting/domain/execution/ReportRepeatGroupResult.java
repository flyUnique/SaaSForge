package io.saasforge.reporting.domain.execution;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ReportRepeatGroupResult(
        ReportScalar groupValue,
        List<ReportRepeatRowResult> rows,
        Map<String, ReportScalar> aggregates,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer rowCount
) {
    public ReportRepeatGroupResult(ReportScalar groupValue, List<ReportRepeatRowResult> rows,
                                   Map<String, ReportScalar> aggregates) {
        this(groupValue, rows, aggregates, null);
    }

    public ReportRepeatGroupResult {
        groupValue = Objects.requireNonNull(groupValue, "groupValue");
        rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        if (rowCount != null && rowCount < rows.size()) {
            throw new IllegalArgumentException("rowCount must cover the available rows");
        }
        aggregates = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(aggregates, "aggregates")));
    }
}
