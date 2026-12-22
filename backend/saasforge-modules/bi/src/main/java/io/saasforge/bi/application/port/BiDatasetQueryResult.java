package io.saasforge.bi.application.port;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record BiDatasetQueryResult(
        List<String> columns,
        List<BiDatasetRow> rows,
        Instant refreshedAt
) {

    public BiDatasetQueryResult {
        columns = List.copyOf(Objects.requireNonNull(columns, "columns"));
        rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        Objects.requireNonNull(refreshedAt, "refreshedAt");
        Set<String> names = new HashSet<>();
        for (String column : columns) {
            if (column == null || column.isBlank() || !names.add(column)) {
                throw new IllegalArgumentException("columns must be unique non-blank names");
            }
        }
        for (BiDatasetRow row : rows) {
            Objects.requireNonNull(row, "row");
            if (!names.equals(row.values().keySet())) {
                throw new IllegalArgumentException("row columns must match declared columns");
            }
        }
    }
}
