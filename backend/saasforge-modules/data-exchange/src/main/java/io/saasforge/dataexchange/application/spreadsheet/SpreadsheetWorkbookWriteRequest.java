package io.saasforge.dataexchange.application.spreadsheet;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public record SpreadsheetWorkbookWriteRequest(String filenamePrefix, List<Sheet> sheets, Instant createdAt) {
    public SpreadsheetWorkbookWriteRequest(String filenamePrefix, List<Sheet> sheets) {
        this(filenamePrefix, sheets, null);
    }

    public SpreadsheetWorkbookWriteRequest { if (filenamePrefix == null || filenamePrefix.isBlank()) throw new IllegalArgumentException("filenamePrefix is required"); sheets = List.copyOf(sheets); }
    public record Sheet(String name, RowSource rows, Map<Integer, Integer> widths, Supplier<List<Merge>> merges) {
        public Sheet(String name, List<Row> rows, Map<Integer, Integer> widths, List<Merge> merges) {
            this(name, listRows(rows), widths, listMerges(merges));
        }

        public Sheet {
            rows = Objects.requireNonNull(rows, "rows");
            widths = Map.copyOf(widths);
            merges = Objects.requireNonNull(merges, "merges");
        }
    }
    @FunctionalInterface
    public interface RowSource {
        void readRows(RowConsumer consumer);
    }
    @FunctionalInterface
    public interface RowConsumer {
        void accept(Row row);
    }
    public record Row(int index, Float height, List<Cell> cells) { public Row { cells = List.copyOf(cells); } }
    public record Cell(int column, Object value, String numberFormat, boolean bold, boolean italic,
                       String horizontalAlignment, String verticalAlignment, String border, String fill,
                       Integer fontSize, String fontColor, String borderTop, String borderRight,
                       String borderBottom, String borderLeft) {
        public Cell(int column, Object value, String numberFormat, boolean bold, boolean italic,
                    String horizontalAlignment, String verticalAlignment, String border, String fill) {
            this(column, value, numberFormat, bold, italic, horizontalAlignment, verticalAlignment, border, fill,
                    null, null, null, null, null, null);
        }
        public Cell {
            if (fontSize != null && (fontSize < 8 || fontSize > 48)) throw new IllegalArgumentException("fontSize must be between 8 and 48");
            if (fontColor != null && !fontColor.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("invalid fontColor");
        }
    }
    public record Merge(int firstRow, int lastRow, int firstColumn, int lastColumn) { }

    private static RowSource listRows(List<Row> rows) {
        List<Row> copied = List.copyOf(rows);
        return consumer -> copied.forEach(consumer::accept);
    }

    private static Supplier<List<Merge>> listMerges(List<Merge> merges) {
        List<Merge> copied = List.copyOf(merges);
        return () -> copied;
    }
}
