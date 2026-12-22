package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.formula.ReportExpression;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportDefinitionContract {

    private static final String KEY_PATTERN = "[a-z][a-z0-9_]{0,63}";

    private ReportDefinitionContract() {
    }

    public static void validate(ReportDefinitionPayload definition) {
        Objects.requireNonNull(definition, "definition");
        validate(definition.parameters(), definition.datasets(), definition.workbook(), definition.resultSlots());
    }

    static void validate(
            List<ReportParameterDefinition> parameters,
            List<ReportDatasetBinding> datasets,
            ReportWorkbook workbook,
            List<ReportResultSlot> resultSlots
    ) {
        unique(parameters.stream().map(ReportParameterDefinition::parameterKey).toList(), "parameterKey");
        unique(datasets.stream().map(ReportDatasetBinding::datasetKey).toList(), "datasetKey");
        unique(resultSlots.stream().map(ReportResultSlot::slotKey).toList(), "slotKey");
        validateWorkbook(workbook.sheets());
        validateSlotReferences(datasets, workbook, resultSlots);
        for (ReportDatasetBinding dataset : datasets) {
            for (ReportExpression expression : dataset.parameterBindings().values()) {
                validateExpression(expression);
            }
        }
        for (ReportSheetDefinition sheet : workbook.sheets()) {
            for (ReportRepeatRegion region : sheet.repeatRegions()) {
                if (region.rowFilter() != null) validateExpression(region.rowFilter());
                if (region.groupByExpression() != null) validateExpression(region.groupByExpression());
            }
            for (ReportCellDefinition cell : sheet.cells()) {
                if (cell.expression() != null) validateExpression(cell.expression());
            }
        }
    }

    private static void validateSlotReferences(
            List<ReportDatasetBinding> datasets,
            ReportWorkbook workbook,
            List<ReportResultSlot> slots
    ) {
        Set<String> datasetKeys = datasets.stream()
                .map(ReportDatasetBinding::datasetKey)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> regionKeys = workbook.sheets().stream()
                .flatMap(sheet -> sheet.repeatRegions().stream())
                .map(ReportRepeatRegion::regionKey)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> cellKeys = workbook.sheets().stream()
                .flatMap(sheet -> sheet.cells().stream())
                .map(ReportCellDefinition::cellKey)
                .collect(java.util.stream.Collectors.toSet());
        Map<String, ReportResultSlot> slotsByKey = new HashMap<>();
        for (ReportResultSlot slot : slots) {
            slotsByKey.put(slot.slotKey(), slot);
        }
        for (ReportResultSlot slot : slots) {
            requireReference(slot.datasetKey(), datasetKeys, "datasetKey");
            requireReference(slot.regionKey(), regionKeys, "regionKey");
            requireReference(slot.cellKey(), cellKeys, "cellKey");
            requireReference(slot.startCellKey(), cellKeys, "startCellKey");
            requireReference(slot.endCellKey(), cellKeys, "endCellKey");
            if (slot.sourceSlotKey() != null) {
                if (slot.slotKey().equals(slot.sourceSlotKey())) {
                    throw new IllegalArgumentException("slot must not reference itself: " + slot.slotKey());
                }
                ReportResultSlot source = slotsByKey.get(slot.sourceSlotKey());
                if (source == null) {
                    throw new IllegalArgumentException("slot references unknown sourceSlotKey: " + slot.sourceSlotKey());
                }
                if (slot.type() == ReportSlotType.TABLE && source.type() != ReportSlotType.TABLE) {
                    throw new IllegalArgumentException("TABLE slot must reference a TABLE slot: " + source.slotKey());
                }
            }
            if (slot.chartSpec() != null) {
                ReportResultSlot tableSlot = slotsByKey.get(slot.chartSpec().tableSlotKey());
                if (tableSlot == null || tableSlot.type() != ReportSlotType.TABLE) {
                    throw new IllegalArgumentException(
                            "chart must reference a TABLE slot: " + slot.chartSpec().tableSlotKey());
                }
            }
        }
        validateSlotCycles(slotsByKey);
    }

    private static void validateSlotCycles(Map<String, ReportResultSlot> slotsByKey) {
        Set<String> completed = new HashSet<>();
        Set<String> active = new HashSet<>();
        for (String slotKey : slotsByKey.keySet()) {
            visitSlotSource(slotKey, slotsByKey, completed, active);
        }
    }

    private static void visitSlotSource(
            String slotKey,
            Map<String, ReportResultSlot> slotsByKey,
            Set<String> completed,
            Set<String> active
    ) {
        if (completed.contains(slotKey)) {
            return;
        }
        if (!active.add(slotKey)) {
            throw new IllegalArgumentException("result slot source graph must not contain cycles");
        }
        String sourceSlotKey = slotsByKey.get(slotKey).sourceSlotKey();
        if (sourceSlotKey != null) {
            visitSlotSource(sourceSlotKey, slotsByKey, completed, active);
        }
        active.remove(slotKey);
        completed.add(slotKey);
    }

    private static void requireReference(String key, Set<String> declaredKeys, String name) {
        if (key != null && !declaredKeys.contains(key)) {
            throw new IllegalArgumentException("slot references unknown " + name + ": " + key);
        }
    }

    static void validateWorkbook(List<ReportSheetDefinition> sheets) {
        unique(sheets.stream().map(ReportSheetDefinition::sheetKey).toList(), "sheetKey");
        Set<String> cellKeys = new HashSet<>();
        Set<String> regionKeys = new HashSet<>();
        for (ReportSheetDefinition sheet : sheets) {
            Map<String, ReportCellDefinition> cells = new HashMap<>();
            for (ReportCellDefinition cell : sheet.cells()) {
                if (!sheet.sheetKey().equals(cell.position().sheetKey())) {
                    throw new IllegalArgumentException("cell position sheetKey must match containing sheet");
                }
                if (!cellKeys.add(cell.cellKey())) throw new IllegalArgumentException("duplicate cellKey: " + cell.cellKey());
                if (cells.put(cell.cellKey(), cell) != null) throw new IllegalArgumentException("duplicate cellKey: " + cell.cellKey());
            }
            for (ReportRepeatRegion region : sheet.repeatRegions()) {
                if (!regionKeys.add(region.regionKey())) throw new IllegalArgumentException("duplicate regionKey: " + region.regionKey());
            }
            validateRegions(sheet.repeatRegions(), validatePairs(sheet));
            validateMergedRanges(sheet.mergedRanges(), cells);
        }
    }

    private static Map<String, String> validatePairs(ReportSheetDefinition sheet) {
        unique(sheet.pairedRegions().stream().map(ReportPairedRegion::pairKey).toList(), "pairKey");
        Map<String, ReportRepeatRegion> regions = new HashMap<>();
        sheet.repeatRegions().forEach(region -> regions.put(region.regionKey(), region));
        Map<String, String> pairs = new HashMap<>();
        for (ReportPairedRegion pair : sheet.pairedRegions()) {
            ReportRepeatRegion left = regions.get(pair.leftRegionKey());
            ReportRepeatRegion right = regions.get(pair.rightRegionKey());
            if (left == null || right == null || left.layout() == null || right.layout() == null
                    || left.startRowIndex() != right.startRowIndex() || left.endRowIndex() != right.endRowIndex()
                    || left.layout().endColumnIndex() >= right.layout().startColumnIndex()) {
                throw new IllegalArgumentException("paired regions require matching row bounds and disjoint left/right column layouts");
            }
            if (pairs.put(left.regionKey(), right.regionKey()) != null
                    || pairs.put(right.regionKey(), left.regionKey()) != null) {
                throw new IllegalArgumentException("repeat region cannot belong to multiple pairs");
            }
            for (ReportCellDefinition cell : sheet.cells()) {
                int row = cell.position().rowIndex();
                int column = cell.position().columnIndex();
                if (row >= left.startRowIndex() && row <= left.endRowIndex()
                        && !(column >= left.layout().startColumnIndex() && column <= left.layout().endColumnIndex())
                        && !(column >= right.layout().startColumnIndex() && column <= right.layout().endColumnIndex())) {
                    throw new IllegalArgumentException("paired template cells must belong to one side");
                }
            }
        }
        return pairs;
    }

    private static void validateRegions(List<ReportRepeatRegion> regions, Map<String, String> pairs) {
        for (int index = 0; index < regions.size(); index++) {
            ReportRepeatRegion left = regions.get(index);
            for (int otherIndex = index + 1; otherIndex < regions.size(); otherIndex++) {
                ReportRepeatRegion right = regions.get(otherIndex);
                if (right.regionKey().equals(pairs.get(left.regionKey()))) continue;
                if (intersects(left.startRowIndex(), left.endRowIndex(), right.startRowIndex(), right.endRowIndex())) {
                    if (contains(left, right) || contains(right, left)) {
                        throw new IllegalArgumentException("RepeatRegion nesting is not supported");
                    }
                    throw new IllegalArgumentException("RepeatRegion overlap is not supported");
                }
            }
        }
    }

    private static void validateMergedRanges(
            List<ReportMergedRange> ranges,
            Map<String, ReportCellDefinition> cells
    ) {
        for (int index = 0; index < ranges.size(); index++) {
            ReportMergedRange left = ranges.get(index);
            CellBounds leftBounds = bounds(left, cells);
            for (int otherIndex = index + 1; otherIndex < ranges.size(); otherIndex++) {
                if (leftBounds.intersects(bounds(ranges.get(otherIndex), cells))) {
                    throw new IllegalArgumentException("merged ranges must not overlap");
                }
            }
        }
    }

    private static CellBounds bounds(
            ReportMergedRange range,
            Map<String, ReportCellDefinition> cells
    ) {
        ReportCellDefinition start = cells.get(range.startCellKey());
        ReportCellDefinition end = cells.get(range.endCellKey());
        if (start == null || end == null) throw new IllegalArgumentException("merged range references unknown cell");
        return new CellBounds(
                Math.min(start.position().rowIndex(), end.position().rowIndex()),
                Math.max(start.position().rowIndex(), end.position().rowIndex()),
                Math.min(start.position().columnIndex(), end.position().columnIndex()),
                Math.max(start.position().columnIndex(), end.position().columnIndex())
        );
    }

    private static void validateExpression(ReportExpression expression) {
        if (expression instanceof ReportExpression.NodeRef || expression instanceof ReportExpression.IndexedLookup) {
            throw new IllegalArgumentException("compiler-only expression nodes are not allowed in definitions");
        }
        if (expression instanceof ReportExpression.RowFieldRef row) {
            requireKey(row.regionKey(), "ROW_FIELD_REF regionKey");
        }
        if (expression instanceof ReportExpression.Unary unary) validateExpression(unary.operand());
        if (expression instanceof ReportExpression.Binary binary) {
            validateExpression(binary.left());
            validateExpression(binary.right());
        }
        if (expression instanceof ReportExpression.FunctionCall call) {
            call.arguments().forEach(ReportDefinitionContract::validateExpression);
        }
        if (expression instanceof ReportExpression.Conditional conditional) {
            validateExpression(conditional.condition());
            validateExpression(conditional.whenTrue());
            validateExpression(conditional.whenFalse());
        }
        if (expression instanceof ReportExpression.Aggregate aggregate) validateExpression(aggregate.expression());
        if (expression instanceof ReportExpression.Lookup lookup) {
            validateExpression(lookup.key());
            if (lookup.defaultValue() != null) validateExpression(lookup.defaultValue());
        }
    }

    static void requireKey(String value, String name) {
        if (value == null || !value.matches(KEY_PATTERN)) {
            throw new IllegalArgumentException(name + " must match " + KEY_PATTERN);
        }
    }

    private static void unique(List<String> keys, String name) {
        Set<String> seen = new HashSet<>();
        for (String key : keys) {
            if (!seen.add(key)) throw new IllegalArgumentException("duplicate " + name + ": " + key);
        }
    }

    private static boolean intersects(int start, int end, int otherStart, int otherEnd) {
        return start <= otherEnd && otherStart <= end;
    }

    private static boolean contains(ReportRepeatRegion outer, ReportRepeatRegion inner) {
        return outer.startRowIndex() <= inner.startRowIndex() && outer.endRowIndex() >= inner.endRowIndex();
    }

    private record CellBounds(int firstRow, int lastRow, int firstColumn, int lastColumn) {
        private boolean intersects(CellBounds other) {
            return ReportDefinitionContract.intersects(firstRow, lastRow, other.firstRow, other.lastRow)
                    && ReportDefinitionContract.intersects(firstColumn, lastColumn, other.firstColumn, other.lastColumn);
        }
    }
}
