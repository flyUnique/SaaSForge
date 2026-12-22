package io.saasforge.cache.core;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;

public record CachePolicyScope(MetadataScope scope, Long appId) {
    public CachePolicyScope {
        requireSupported(scope);
        new io.saasforge.metadata.MetadataOwner(scope, appId, null)
                .requireSupported(java.util.Set.of(MetadataScope.GLOBAL, MetadataScope.APP));
    }
    public static CachePolicyScope global() { return new CachePolicyScope(MetadataScope.GLOBAL, null); }
    public static CachePolicyScope app(Long appId) { return new CachePolicyScope(MetadataScope.APP, appId); }
    public static CachePolicyScope from(SecurityContext context, MetadataScope scope) {
        requireSupported(scope);
        return switch (scope) {
            case APP -> app(context.appId());
            case GLOBAL -> global();
            case TENANT -> throw new IllegalArgumentException("Cache policies do not support TENANT scope");
        };
    }
    public static void requireSupported(MetadataScope scope) {
        if (scope != MetadataScope.APP && scope != MetadataScope.GLOBAL) {
            throw new IllegalArgumentException("Cache policies require APP or GLOBAL scope");
        }
    }
    public MetadataIdentity identity(String scene) { return new MetadataIdentity(scope, appId, "CACHE_POLICY", scene); }
}
