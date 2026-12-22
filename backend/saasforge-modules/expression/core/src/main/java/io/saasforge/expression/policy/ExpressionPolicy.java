package io.saasforge.expression.policy;

import java.util.Objects;
import java.util.Set;

public record ExpressionPolicy(
        String securityProfileVersion,
        ExpressionTrustLevel trustLevel,
        Set<String> allowedVariableRoots,
        Set<String> allowedFunctions,
        ExpressionHardLimits hardLimits
) {
    private static final Set<String> SAFE_V1_ROOTS = Set.of("input", "workflow", "variables", "evaluation");

    public ExpressionPolicy {
        if (securityProfileVersion == null || securityProfileVersion.isBlank()) {
            throw new IllegalArgumentException("securityProfileVersion is required");
        }
        securityProfileVersion = securityProfileVersion.trim();
        Objects.requireNonNull(trustLevel, "trustLevel");
        allowedVariableRoots = immutableTextSet(allowedVariableRoots, "allowedVariableRoots");
        allowedFunctions = immutableTextSet(allowedFunctions, "allowedFunctions");
        Objects.requireNonNull(hardLimits, "hardLimits");
        if (securityProfileVersion.endsWith("SAFE_V1")) {
            if (trustLevel != ExpressionTrustLevel.UNTRUSTED_AUTHOR) {
                throw new IllegalArgumentException("SAFE_V1 requires UNTRUSTED_AUTHOR");
            }
            if (!SAFE_V1_ROOTS.containsAll(allowedVariableRoots)) {
                throw new IllegalArgumentException("SAFE_V1 allows only documented variable roots");
            }
        }
    }

    private static Set<String> immutableTextSet(Set<String> values, String name) {
        Objects.requireNonNull(values, name);
        if (values.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException(name + " must contain non-blank values");
        }
        return java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(values.stream().map(String::trim).toList()));
    }
}
