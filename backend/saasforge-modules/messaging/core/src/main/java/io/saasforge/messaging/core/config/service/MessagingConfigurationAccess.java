package io.saasforge.messaging.core.config.service;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class MessagingConfigurationAccess {
    private MessagingConfigurationAccess() { }
    public static Long require(SecurityContext context, MetadataOwner owner, String resource, String action) {
        MessagingConfigValues.owner(owner);
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null || context.actor().actorId() <= 0
                || context.authMethod() != AuthenticationMethod.BEARER
                || !context.hasPermission("messaging:" + resource + ":" + action)) {
            throw MessagingConfigurationErrors.forbidden();
        }
        if (owner.scope() == MetadataScope.APP && !owner.appId().equals(context.appId())) {
            throw MessagingConfigurationErrors.forbidden();
        }
        if (owner.scope() == MetadataScope.GLOBAL
                && (!context.isSuperAdmin() || !"ADMIN".equals(context.tenantContext().tenantType()))) {
            throw MessagingConfigurationErrors.forbidden();
        }
        return context.actor().actorId();
    }
}
