package io.saasforge.managedfunction.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public record ManagedFunctionRoutePlan(
        String functionCode,
        String invocationCode,
        String routeConfigVersion,
        List<ManagedFunctionTargetSnapshot> candidates
) {

    public ManagedFunctionRoutePlan {
        functionCode = requireUnpaddedText(functionCode, "functionCode");
        invocationCode = requireUnpaddedText(invocationCode, "invocationCode");
        routeConfigVersion = requireUnpaddedText(routeConfigVersion, "routeConfigVersion");
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalArgumentException("managed function route candidates must not be empty");
        }
        Set<String> codes = new HashSet<>();
        for (ManagedFunctionTargetSnapshot candidate : candidates) {
            if (candidate == null) {
                throw new IllegalArgumentException("managed function route candidate is required");
            }
            if (!candidate.enabled() || candidate.weight() <= 0) {
                throw new IllegalArgumentException(
                        "managed function route candidates must be enabled positive-weight targets");
            }
            if (!codes.add(candidate.code())) {
                throw new IllegalArgumentException(
                        "managed function duplicate candidate code: " + candidate.code());
            }
            if (!routeConfigVersion.equals(candidate.routeConfigVersion())) {
                throw new IllegalArgumentException(
                        "managed function route candidates must share the plan routeConfigVersion");
            }
        }
        candidates = List.copyOf(candidates);
    }

    public ManagedFunctionTargetSnapshot primary() {
        return candidates.getFirst();
    }

    private static String requireUnpaddedText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function route " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function route " + field + " must not have surrounding whitespace");
        }
        return value;
    }
}
