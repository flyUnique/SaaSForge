package io.saasforge.expression.schema;

import java.util.List;
import java.util.Objects;

public record ExpressionContextSchema(
        String schemaVersion,
        List<ExpressionSchemaField> fields
) {
    public ExpressionContextSchema {
        if (schemaVersion == null || schemaVersion.isBlank()) {
            throw new IllegalArgumentException("schemaVersion is required");
        }
        schemaVersion = schemaVersion.trim();
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
        fields.forEach(field -> Objects.requireNonNull(field, "fields contains null"));
    }
}
