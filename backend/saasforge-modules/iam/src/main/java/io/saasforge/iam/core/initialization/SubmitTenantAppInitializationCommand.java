package io.saasforge.iam.core.initialization;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record SubmitTenantAppInitializationCommand(
        SecurityContext context,
        Long tenantId,
        Long appId,
        String triggerMode
) {
    public SubmitTenantAppInitializationCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        triggerMode = IamTenantAppInitializationRoleDefinition.requireText(triggerMode, "triggerMode must not be blank");
    }
}
