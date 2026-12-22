package io.saasforge.reporting.application.export;

import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/** Presentation-only zip of two already evaluated row streams. */
final class ReportPairedRegionProjection {
    private ReportPairedRegionProjection() { }

    static List<ReportSpreadsheetPort.Row> zip(List<ReportSpreadsheetPort.Row> left, List<ReportSpreadsheetPort.Row> right) {
        TreeMap<Integer, ReportSpreadsheetPort.Row> rows = new TreeMap<>();
        for (List<ReportSpreadsheetPort.Row> side : List.of(left, right)) {
            for (ReportSpreadsheetPort.Row row : side) {
                rows.merge(row.index(), row, (first, second) -> {
                    List<ReportSpreadsheetPort.Cell> cells = new ArrayList<>(first.cells());
                    cells.addAll(second.cells());
                    Float height = first.height();
                    if (height == null) height = second.height();
                    else if (second.height() != null) height = Math.max(height, second.height());
                    return new ReportSpreadsheetPort.Row(row.index(), height,
                            cells.stream().sorted(Comparator.comparingInt(ReportSpreadsheetPort.Cell::column)).toList());
                });
            }
        }
        return List.copyOf(rows.values());
    }
}
