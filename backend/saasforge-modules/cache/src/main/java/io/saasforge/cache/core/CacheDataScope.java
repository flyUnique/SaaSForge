package io.saasforge.cache.core;

import java.util.Objects;

public record CacheDataScope(Kind kind, Long appId, Long tenantId) {
    public enum Kind { GLOBAL, APP, TENANT }
    public CacheDataScope {
        Objects.requireNonNull(kind, "kind");
        if (kind == Kind.GLOBAL ? appId != null || tenantId != null
                : appId == null || appId <= 0 || (kind == Kind.APP ? tenantId != null : tenantId == null || tenantId <= 0)) {
            throw new IllegalArgumentException("Invalid cache data scope");
        }
    }
    public static CacheDataScope global() { return new CacheDataScope(Kind.GLOBAL, null, null); }
    public static CacheDataScope app(Long appId) { return new CacheDataScope(Kind.APP, appId, null); }
    public static CacheDataScope tenant(Long appId, Long tenantId) { return new CacheDataScope(Kind.TENANT, appId, tenantId); }
    public String keyPart() { return kind + ":" + appId + ":" + tenantId; }
}
