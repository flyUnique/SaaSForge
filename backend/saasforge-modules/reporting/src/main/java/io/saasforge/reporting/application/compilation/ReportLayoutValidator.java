package io.saasforge.reporting.application.compilation;

import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportMergedRange;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ReportLayoutValidator {

    public void validate(ReportDefinitionPayload definition, List<ReportValidationIssue> issues) {
        for (ReportSheetDefinition sheet : definition.workbook().sheets()) {
            Set<String> positions = new HashSet<>();
            Map<String, ReportCellDefinition> cells = new HashMap<>();
            for (ReportCellDefinition cell : sheet.cells()) {
                if (!positions.add(cell.position().rowIndex() + ":" + cell.position().columnIndex())) {
                    issues.add(issue("REPORT_DUPLICATE_PHYSICAL_CELL", cell.cellKey()));
                }
                cells.put(cell.cellKey(), cell);
            }
            for (ReportMergedRange range : sheet.mergedRanges()) {
                CellBounds bounds = bounds(range, cells);
                for (ReportRepeatRegion region : sheet.repeatRegions()) {
                    if (crosses(bounds, region)) {
                        issues.add(issue("REPORT_MERGED_RANGE_CROSSES_REGION",
                                range.startCellKey()));
                    }
                }
            }
        }
    }

    private static boolean crosses(CellBounds range, ReportRepeatRegion region) {
        boolean rowsIntersect = range.firstRow() <= region.endRowIndex()
                && region.startRowIndex() <= range.lastRow();
        boolean rowsInside = range.firstRow() >= region.startRowIndex()
                && range.lastRow() <= region.endRowIndex();
        if (region.layout() == null) {
            return rowsIntersect && !rowsInside;
        }
        boolean columnsIntersect = range.firstColumn() <= region.layout().endColumnIndex()
                && region.layout().startColumnIndex() <= range.lastColumn();
        boolean columnsInside = range.firstColumn() >= region.layout().startColumnIndex()
                && range.lastColumn() <= region.layout().endColumnIndex();
        return rowsIntersect && columnsIntersect && !(rowsInside && columnsInside);
    }

    private static CellBounds bounds(ReportMergedRange range, Map<String, ReportCellDefinition> cells) {
        ReportCellDefinition start = cells.get(range.startCellKey());
        ReportCellDefinition end = cells.get(range.endCellKey());
        if (start == null || end == null) {
            return new CellBounds(0, 0, 0, 0);
        }
        return new CellBounds(
                Math.min(start.position().rowIndex(), end.position().rowIndex()),
                Math.max(start.position().rowIndex(), end.position().rowIndex()),
                Math.min(start.position().columnIndex(), end.position().columnIndex()),
                Math.max(start.position().columnIndex(), end.position().columnIndex()));
    }

    private static ReportValidationIssue issue(String code, String location) {
        return new ReportValidationIssue(code, code, location, List.of());
    }

    private record CellBounds(int firstRow, int lastRow, int firstColumn, int lastColumn) {
    }
}
