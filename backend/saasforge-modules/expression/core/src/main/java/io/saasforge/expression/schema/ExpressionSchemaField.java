package io.saasforge.expression.schema;

import java.util.Objects;

public record ExpressionSchemaField(
        String path,
        ExpressionValueType type,
        ExpressionValueType elementType,
        boolean nullable,
        boolean required,
        String dataClassification
) {
    public ExpressionSchemaField {
        path = requireText(path, "path");
        Objects.requireNonNull(type, "type");
        if (type == ExpressionValueType.LIST) {
            if (elementType != ExpressionValueType.BOOLEAN
                    && elementType != ExpressionValueType.NUMBER
                    && elementType != ExpressionValueType.STRING) {
                throw new IllegalArgumentException(
                        "LIST elementType must be BOOLEAN, NUMBER, or STRING");
            }
        } else if (elementType != null) {
            throw new IllegalArgumentException("elementType is only valid for LIST fields");
        }
        dataClassification = requireText(dataClassification, "dataClassification");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }
}
