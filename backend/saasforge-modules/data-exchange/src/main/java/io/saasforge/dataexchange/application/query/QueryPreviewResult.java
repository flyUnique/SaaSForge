package io.saasforge.dataexchange.application.query;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record QueryPreviewResult(
        List<QueryPreviewColumn> columns,
        List<Map<String, Object>> rows
) {

    public QueryPreviewResult {
        columns = List.copyOf(Objects.requireNonNull(columns, "columns"));
        rows = Objects.requireNonNull(rows, "rows").stream()
                .map(row -> Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(row, "row"))))
                .toList();
    }
}
