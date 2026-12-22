package io.saasforge.reporting.domain.execution;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ReportRepeatRegionResult(
        String regionKey,
        List<ReportRepeatRowResult> rows,
        List<ReportRepeatGroupResult> groups,
        Map<String, ReportScalar> regionAggregates,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer rowCount
) {
    public ReportRepeatRegionResult(String regionKey, List<ReportRepeatRowResult> rows,
                                    List<ReportRepeatGroupResult> groups, Map<String, ReportScalar> regionAggregates) {
        this(regionKey, rows, groups, regionAggregates, null);
    }

    public ReportRepeatRegionResult {
        regionKey = Objects.requireNonNull(regionKey, "regionKey");
        rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        if (rowCount != null && rowCount < rows.size()) {
            throw new IllegalArgumentException("rowCount must cover the available rows");
        }
        groups = List.copyOf(Objects.requireNonNull(groups, "groups"));
        regionAggregates = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(regionAggregates, "regionAggregates")));
    }

    public int totalRows() {
        return rowCount == null ? rows.size() : rowCount;
    }
}
