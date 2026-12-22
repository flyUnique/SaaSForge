package io.saasforge.dataexchange.application.importing;

import java.util.List;

public record ImportBatch(List<ImportRow> rows) {

    public ImportBatch {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    public int size() {
        return rows.size();
    }
}
