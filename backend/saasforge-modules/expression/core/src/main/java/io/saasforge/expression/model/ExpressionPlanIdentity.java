package io.saasforge.expression.model;

import java.util.Objects;

public record ExpressionPlanIdentity(
        ExpressionScopeKey scope,
        String resourceNamespace,
        String resourceId,
        long resourceVersion,
        String componentKey,
        String expressionKey
) {
    public ExpressionPlanIdentity {
        Objects.requireNonNull(scope, "scope");
        resourceNamespace = requireText(resourceNamespace, "resourceNamespace");
        resourceId = requireText(resourceId, "resourceId");
        if (resourceVersion <= 0) {
            throw new IllegalArgumentException("resourceVersion must be positive");
        }
        componentKey = requireText(componentKey, "componentKey");
        expressionKey = requireText(expressionKey, "expressionKey");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }
}
