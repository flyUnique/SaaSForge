package io.saasforge.reporting.application.preview;

import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ReportPreviewResult(
        Map<String, ReportScalar> cellValues,
        Map<String, ReportRepeatRegionResult> regionResults,
        Map<String, ReportSlotResult> slotResults,
        List<ReportValidationIssue> diagnostics,
        List<ReportDependency> dependencies,
        Map<String, String> datasetExecutionStamps
) {
    public ReportPreviewResult {
        cellValues = immutableMap(cellValues);
        regionResults = immutableMap(regionResults);
        slotResults = immutableMap(slotResults);
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
        datasetExecutionStamps = immutableMap(datasetExecutionStamps);
    }

    private static <T> Map<String, T> immutableMap(Map<String, T> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values, "values")));
    }
}
