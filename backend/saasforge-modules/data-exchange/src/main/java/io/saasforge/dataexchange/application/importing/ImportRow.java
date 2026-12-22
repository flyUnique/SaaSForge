package io.saasforge.dataexchange.application.importing;

import java.util.LinkedHashMap;
import java.util.Map;

public record ImportRow(
        long rowNumber,
        Map<String, String> cells
) {

    public ImportRow {
        if (rowNumber < 1) {
            throw new IllegalArgumentException("rowNumber must be positive");
        }
        cells = cells == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(cells));
    }
}
