package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportComputationResult(Map<String, ReportScalar> cellValues,
                                      Map<String, ReportRepeatRegionResult> regionResults,
                                      Map<String, ReportSlotResult> slotResults,
                                      Map<String, String> datasetExecutionStamps,
                                      Instant startedAt, Instant completedAt) {
    public ReportComputationResult {
        cellValues = immutable(cellValues); regionResults = immutable(regionResults); slotResults = immutable(slotResults);
        datasetExecutionStamps = immutable(datasetExecutionStamps); startedAt = Objects.requireNonNull(startedAt); completedAt = Objects.requireNonNull(completedAt);
    }
    private static <T> Map<String, T> immutable(Map<String, T> values) { return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values))); }
}
