package io.saasforge.dataexchange.application.spreadsheet;

import java.util.List;

public record SpreadsheetBatch(List<SpreadsheetRow> rows) {

    public SpreadsheetBatch {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    public int size() {
        return rows.size();
    }
}
