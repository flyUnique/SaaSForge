package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class MetadataAccess {
    private MetadataAccess() { }
    public static void requireContext(SecurityContext context, MetadataIdentity identity) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() <= 0 || context.authMethod() != AuthenticationMethod.BEARER
                || context.appId() <= 0 || context.tenantId() <= 0
                || identity == null
                || identity.scope() != MetadataScope.GLOBAL && !identity.appId().equals(context.appId())
                || identity.scope() == MetadataScope.TENANT && !identity.tenantId().equals(context.tenantId())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ACCESS_DENIED", "Metadata access denied");
        }
    }
}
