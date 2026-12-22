package io.saasforge.ocr.adapter.provider;

import io.saasforge.ocr.domain.OcrTable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Uses explicit provider coordinates; merged cells retain their top-left text. */
public final class OcrTableAssembler {
    private static final int MAX_CELLS = 1_000_000;
    private OcrTableAssembler() { }

    public record Cell(int row, int column, int rowEnd, int columnEnd, String text) {
        public Cell {
            if (row < 0 || column < 0 || rowEnd <= row || columnEnd <= column) {
                throw invalidTable();
            }
        }
    }

    public static OcrTable assemble(List<Cell> cells, int declaredRows, int declaredColumns) {
        int rows = declaredRows;
        int columns = declaredColumns;
        for (Cell cell : cells) {
            rows = Math.max(rows, cell.rowEnd());
            columns = Math.max(columns, cell.columnEnd());
        }
        if (rows < 0 || columns < 0 || (long) rows * columns > MAX_CELLS) {
            throw invalidTable();
        }
        List<List<String>> values = new ArrayList<>(rows);
        for (int row = 0; row < rows; row++) {
            values.add(new ArrayList<>(Collections.nCopies(columns, "")));
        }
        for (Cell cell : cells) {
            values.get(cell.row()).set(cell.column(), cell.text() == null ? "" : cell.text());
        }
        return new OcrTable(values);
    }

    public static ProviderException invalidTable() {
        return new ProviderException("OCR_PROVIDER_RESPONSE_INVALID", "provider table coordinates are invalid", false, true);
    }
}
