package io.saasforge.expression.error;

import java.util.Objects;

public record ExpressionDiagnostic(
        String ruleId,
        String path,
        int line,
        int column,
        ExpressionErrorCode code
) {
    public ExpressionDiagnostic {
        ruleId = requireText(ruleId, "ruleId");
        path = requireText(path, "path");
        if (line <= 0 || column <= 0) {
            throw new IllegalArgumentException("line and column must be positive");
        }
        Objects.requireNonNull(code, "code");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }
}
