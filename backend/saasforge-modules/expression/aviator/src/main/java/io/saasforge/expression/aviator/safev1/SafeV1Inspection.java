package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.schema.ExpressionValueType;

import java.util.List;
import java.util.Objects;

public record SafeV1Inspection(
        String canonicalSource,
        ExpressionValueType resultType,
        List<String> variablePaths,
        List<String> functionNames,
        int tokenCount,
        int astNodes,
        int astDepth
) {
    public SafeV1Inspection {
        if (canonicalSource == null || canonicalSource.isBlank()) {
            throw new IllegalArgumentException("canonicalSource is required");
        }
        Objects.requireNonNull(resultType, "resultType");
        variablePaths = List.copyOf(Objects.requireNonNull(variablePaths, "variablePaths"));
        functionNames = List.copyOf(Objects.requireNonNull(functionNames, "functionNames"));
        if (tokenCount < 1 || astNodes < 1 || astDepth < 1) {
            throw new IllegalArgumentException("SAFE_V1 metrics must be positive");
        }
    }
}
