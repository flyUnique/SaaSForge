package io.saasforge.expression.model;

import io.saasforge.expression.policy.ExpressionPolicy;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record ExpressionAuthoringProfile(
        ExpressionPolicy policy,
        Set<String> supportedOperators,
        ExpressionExecutionMode executionMode
) {
    public ExpressionAuthoringProfile {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(supportedOperators, "supportedOperators");
        Objects.requireNonNull(executionMode, "executionMode");
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String operator : supportedOperators) {
            if (operator == null || operator.isBlank()) {
                throw new IllegalArgumentException(
                        "supportedOperators must contain non-blank values");
            }
            normalized.add(operator.trim());
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("supportedOperators must not be empty");
        }
        supportedOperators = Set.copyOf(normalized);
    }
}
