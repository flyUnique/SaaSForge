package io.saasforge.security;

import java.util.Objects;

public record SecurityDataScope(
        String resourceCode,
        DataScopeType scopeType,
        String bindingId
) {
    public SecurityDataScope {
        if (resourceCode == null || resourceCode.isBlank()) {
            throw new IllegalArgumentException("resourceCode must not be blank");
        }
        Objects.requireNonNull(scopeType, "scopeType must not be null");
    }
}
