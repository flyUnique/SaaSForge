package io.saasforge.iam.core.access;

import io.saasforge.security.DataScopeType;

import java.util.Objects;

public record IamDataScope(
        Long dataScopeId,
        Long tenantId,
        String resourceCode,
        DataScopeType scopeType,
        String bindingType,
        String bindingId,
        String description
) {
    public IamDataScope {
        Objects.requireNonNull(dataScopeId, "dataScopeId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(resourceCode, "resourceCode must not be null");
        Objects.requireNonNull(scopeType, "scopeType must not be null");
    }
}
