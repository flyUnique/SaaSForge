package io.saasforge.reporting.domain.definition;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ReportSheetDefinition(
        String sheetKey,
        String title,
        List<ReportCellDefinition> cells,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<Integer, Double> columnWidths,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<Integer, Double> rowHeights,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReportSheetFreeze freeze,
        List<ReportMergedRange> mergedRanges,
        List<ReportRepeatRegion> repeatRegions,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ReportPairedRegion> pairedRegions
) {
    public ReportSheetDefinition {
        ReportDefinitionContract.requireKey(sheetKey, "sheetKey");
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("sheet title is required");
        }
        cells = List.copyOf(Objects.requireNonNull(cells, "cells"));
        columnWidths = dimensions(columnWidths, "columnWidths");
        rowHeights = dimensions(rowHeights, "rowHeights");
        mergedRanges = List.copyOf(Objects.requireNonNull(mergedRanges, "mergedRanges"));
        pairedRegions = pairedRegions == null ? List.of() : List.copyOf(pairedRegions);
        repeatRegions = List.copyOf(Objects.requireNonNull(repeatRegions, "repeatRegions"));
    }

    public ReportSheetDefinition(
            String sheetKey,
            String title,
            List<ReportCellDefinition> cells,
            List<ReportMergedRange> mergedRanges,
            List<ReportRepeatRegion> repeatRegions
    ) {
        this(sheetKey, title, cells, Map.of(), Map.of(), null, mergedRanges, repeatRegions);
    }

    public ReportSheetDefinition(String sheetKey, String title, List<ReportCellDefinition> cells,
                                 Map<Integer, Double> columnWidths, Map<Integer, Double> rowHeights,
                                 ReportSheetFreeze freeze, List<ReportMergedRange> mergedRanges,
                                 List<ReportRepeatRegion> repeatRegions) {
        this(sheetKey, title, cells, columnWidths, rowHeights, freeze, mergedRanges, repeatRegions, List.of());
    }

    private static Map<Integer, Double> dimensions(Map<Integer, Double> values, String name) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        values.forEach((index, size) -> {
            if (index == null || index < 0 || size == null || !Double.isFinite(size) || size <= 0) {
                throw new IllegalArgumentException(
                        name + " must contain non-negative indexes and positive sizes");
            }
        });
        return Map.copyOf(values);
    }
}
