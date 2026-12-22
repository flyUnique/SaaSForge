package io.saasforge.iam.core.access;

import io.saasforge.security.DataScopeType;

import java.util.Objects;

public record IamDataScopeGrant(
        String resourceCode,
        DataScopeType scopeType,
        String bindingId
) {
    public IamDataScopeGrant {
        if (resourceCode == null || resourceCode.isBlank()) {
            throw new IllegalArgumentException("resourceCode must not be blank");
        }
        Objects.requireNonNull(scopeType, "scopeType must not be null");
    }
}
