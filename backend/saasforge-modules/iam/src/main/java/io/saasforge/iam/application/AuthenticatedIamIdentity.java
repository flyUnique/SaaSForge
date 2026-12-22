package io.saasforge.iam.application;

import io.saasforge.security.TenantContext;

import java.util.List;
import java.util.Objects;

public record AuthenticatedIamIdentity(
        Long userId,
        String displayName,
        List<TenantContext> tenants
) {
    public AuthenticatedIamIdentity {
        Objects.requireNonNull(userId, "userId must not be null");
        tenants = List.copyOf(Objects.requireNonNull(tenants, "tenants must not be null"));
    }
}
