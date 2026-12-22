package io.saasforge.reporting.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public interface ReportSpreadsheetPort {
    GeneratedWorkbook write(Workbook workbook);
    default GeneratedWorkbook write(StreamingWorkbook workbook) {
        List<Sheet> sheets = workbook.sheets().stream()
                .map(sheet -> {
                    java.util.ArrayList<Row> rows = new java.util.ArrayList<>();
                    sheet.rows().readRows(rows::add);
                    return new Sheet(sheet.name(), rows, sheet.columnWidths(), sheet.merges().get());
                })
                .toList();
        return write(new Workbook(workbook.filenamePrefix(), sheets));
    }
    default GeneratedWorkbook write(StreamingWorkbook workbook, Instant createdAt) {
        return write(workbook);
    }

    record Workbook(String filenamePrefix, List<Sheet> sheets) { public Workbook { sheets = List.copyOf(sheets); } }
    record Sheet(String name, List<Row> rows, Map<Integer, Integer> columnWidths, List<Merge> merges) { public Sheet { rows = List.copyOf(rows); columnWidths = Map.copyOf(columnWidths); merges = List.copyOf(merges); } }
    record StreamingWorkbook(String filenamePrefix, List<StreamingSheet> sheets) { public StreamingWorkbook { sheets = List.copyOf(sheets); } }
    record StreamingSheet(String name, RowSource rows, Map<Integer, Integer> columnWidths, Supplier<List<Merge>> merges) {
        public StreamingSheet {
            rows = Objects.requireNonNull(rows, "rows");
            columnWidths = Map.copyOf(columnWidths);
            merges = Objects.requireNonNull(merges, "merges");
        }
    }
    @FunctionalInterface
    interface RowSource {
        void readRows(RowConsumer consumer);
    }
    @FunctionalInterface
    interface RowConsumer {
        void accept(Row row);
    }
    record Row(int index, Float height, List<Cell> cells) { public Row { cells = List.copyOf(cells); } }
    record Cell(int column, Object value, Style style) { }
    record Merge(int firstRow, int lastRow, int firstColumn, int lastColumn) { }
    record Style(String numberFormat, boolean bold, boolean italic, String horizontalAlignment, String verticalAlignment,
                 String border, String fill, Integer fontSize, String fontColor,
                 String borderTop, String borderRight, String borderBottom, String borderLeft) {
        public Style(String numberFormat, boolean bold, boolean italic, String horizontalAlignment,
                     String verticalAlignment, String border, String fill) {
            this(numberFormat, bold, italic, horizontalAlignment, verticalAlignment, border, fill,
                    null, null, null, null, null, null);
        }
    }
    record GeneratedWorkbook(String filename, String contentType, byte[] bytes, String checksumSha256) { public GeneratedWorkbook { bytes = bytes.clone(); } @Override public byte[] bytes() { return bytes.clone(); } }
}
