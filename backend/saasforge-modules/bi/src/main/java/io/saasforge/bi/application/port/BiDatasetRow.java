package io.saasforge.bi.application.port;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record BiDatasetRow(Map<String, BiScalar> values) {

    public BiDatasetRow {
        Objects.requireNonNull(values, "values");
        LinkedHashMap<String, BiScalar> copy = new LinkedHashMap<>();
        values.forEach((column, value) -> {
            if (column == null || column.isBlank()) {
                throw new IllegalArgumentException("column name must not be blank");
            }
            copy.put(column, Objects.requireNonNull(value, "row scalar"));
        });
        values = Collections.unmodifiableMap(copy);
    }
}
