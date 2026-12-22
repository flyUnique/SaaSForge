package io.saasforge.managedfunction.application;

import java.util.Objects;

public record ManagedFunctionRouteBinding(
        ManagedFunctionRouteReference routeReference,
        String functionCode,
        String affinityKey,
        String routeConfigVersion,
        ManagedFunctionTargetSnapshot target,
        String bindingDigest
) {

    public ManagedFunctionRouteBinding {
        Objects.requireNonNull(routeReference, "routeReference must not be null");
        functionCode = requireText(functionCode, "functionCode");
        affinityKey = requireText(affinityKey, "affinityKey");
        routeConfigVersion = requireText(routeConfigVersion, "routeConfigVersion");
        Objects.requireNonNull(target, "target must not be null");
        bindingDigest = requireText(bindingDigest, "bindingDigest");
        if (!routeConfigVersion.equals(target.routeConfigVersion())) {
            throw new IllegalArgumentException("binding routeConfigVersion must match target routeConfigVersion");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function route binding " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function route binding " + field + " must not have surrounding whitespace");
        }
        return value;
    }
}
