package io.saasforge.metadata;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import java.util.Set;

/** An exact history and mutation namespace; never a visibility lookup context. */
public record MetadataOwner(MetadataScope scope,
                            @JsonSerialize(using = ToStringSerializer.class) Long appId,
                            @JsonSerialize(using = ToStringSerializer.class) Long tenantId) {
    public MetadataOwner {
        if (scope == null) {
            throw new IllegalArgumentException("metadata scope is required");
        }
        boolean valid = switch (scope) {
            case GLOBAL -> appId == null && tenantId == null;
            case APP -> positive(appId) && tenantId == null;
            case TENANT -> positive(appId) && positive(tenantId);
        };
        if (!valid) {
            throw new IllegalArgumentException("Explicit GLOBAL, APP/app or TENANT/app/tenant owner required; appId and tenantId must be positive when present");
        }
    }

    public static MetadataOwner global() {
        return new MetadataOwner(MetadataScope.GLOBAL, null, null);
    }

    public static MetadataOwner app(Long appId) {
        return new MetadataOwner(MetadataScope.APP, appId, null);
    }

    public static MetadataOwner tenant(Long appId, Long tenantId) {
        return new MetadataOwner(MetadataScope.TENANT, appId, tenantId);
    }

    public MetadataOwner requireSupported(Set<MetadataScope> supportedScopes) {
        if (supportedScopes == null || !supportedScopes.contains(scope)) {
            throw new IllegalArgumentException("Unsupported metadata scope: " + scope);
        }
        return this;
    }

    private static boolean positive(Long id) {
        return id != null && id > 0;
    }
}
