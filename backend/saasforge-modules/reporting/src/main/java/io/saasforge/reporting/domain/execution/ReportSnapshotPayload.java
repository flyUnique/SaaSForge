package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportSnapshotPayload(Map<String, ReportScalar> cellValues,
                                    Map<String, ReportRepeatRegionResult> regionResults,
                                    Map<String, ReportSlotResult> slotResults) {

    public ReportSnapshotPayload {
        cellValues = immutableMap(cellValues, "cellValues");
        regionResults = immutableMap(regionResults, "regionResults");
        slotResults = immutableMap(slotResults, "slotResults");
    }

    private static <T> Map<String, T> immutableMap(Map<String, T> values, String name) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values, name)));
    }
}
