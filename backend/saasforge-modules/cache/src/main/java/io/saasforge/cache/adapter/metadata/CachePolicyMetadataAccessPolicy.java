package io.saasforge.cache.adapter.metadata;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

public final class CachePolicyMetadataAccessPolicy implements MetadataResourceAccessPolicy {
    private final AuthorizationPort authorization;
    public CachePolicyMetadataAccessPolicy(AuthorizationPort authorization) { this.authorization = authorization; }
    @Override public String resourceType() { return "CACHE_POLICY"; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) { require(context, identity, "cache:policy:read"); }
    @Override public void requireWrite(SecurityContext context, MetadataIdentity identity) { require(context, identity, "cache:policy:write"); }
    public void requireRestore(SecurityContext context, MetadataIdentity identity) { require(context, identity, "cache:policy:restore"); requireWrite(context, identity); }
    public void requireRuntime(SecurityContext context) { require(context, new MetadataIdentity(MetadataScope.APP, context.appId(), "CACHE_POLICY", "runtime"), "cache:runtime:read"); }
    private void require(SecurityContext context, MetadataIdentity identity, String permission) {
        MetadataAccess.requireContext(context, identity);
        if (!identity.resourceType().equals(resourceType())
                || identity.scope() != MetadataScope.APP && identity.scope() != MetadataScope.GLOBAL
                || identity.scope() == MetadataScope.GLOBAL && !context.isSuperAdmin()) throw new ApplicationException(ErrorType.FORBIDDEN, "CACHE_POLICY_ACCESS_DENIED", "Cache policy access denied");
        var decision = authorization.authorize(context, new AuthorizationRequest(permission, "cache:policy", DataScopeType.ALL, context.tenantId()));
        if (!decision.isAllowed()) throw new ApplicationException(ErrorType.FORBIDDEN, decision.errorCode(), decision.message());
    }
}
