package io.saasforge.dataexchange.application.query;

import java.util.Objects;
import java.util.Set;

public record PublishedQueryColumn(String name, String type, boolean sensitive) {

    private static final Set<String> SCALAR_TYPES = Set.of(
            "string", "boolean", "integer", "number", "decimal", "date", "time", "datetime"
    );

    public PublishedQueryColumn {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        if (name.isBlank() || !name.equals(name.trim())) {
            throw new IllegalArgumentException("published query column name must be non-blank and trimmed");
        }
        if (!SCALAR_TYPES.contains(type)) {
            throw new IllegalArgumentException("published query column type must be scalar");
        }
    }
}
