package io.saasforge.iam.application;

import java.util.Objects;

public record DeleteManagedTenantCommand(Long tenantId) {
    public DeleteManagedTenantCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
    }
}
