package io.saasforge.dataexchange.application.spreadsheet;

import java.util.LinkedHashMap;
import java.util.Map;

public record SpreadsheetRow(long rowNumber, Map<String, String> cells) {

    public SpreadsheetRow {
        if (rowNumber < 1) {
            throw new IllegalArgumentException("rowNumber must be positive");
        }
        cells = cells == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(cells));
    }
}
