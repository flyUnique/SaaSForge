package io.saasforge.iam.core.initialization;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CreateTenantAppInitializationTemplateCommand(
        SecurityContext context,
        Long appId,
        String templateCode,
        String templateName,
        String description
) {
    public CreateTenantAppInitializationTemplateCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        templateCode = IamTenantAppInitializationRoleDefinition.requireText(templateCode, "templateCode must not be blank");
        templateName = IamTenantAppInitializationRoleDefinition.requireText(templateName, "templateName must not be blank");
    }
}
