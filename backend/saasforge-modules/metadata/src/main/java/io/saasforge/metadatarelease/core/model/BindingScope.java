package io.saasforge.metadatarelease.core.model;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.Objects;
import java.util.Set;

/** Target resource ownership and authorization intent remain separate from the original caller. */
public record BindingScope(ReleaseAccess access, NativeMetadataOwner owner, String permission) {
    private static final Set<String> PERMISSIONS = Set.of("metadata-release:binding:read", "metadata-release:binding:write",
            "metadata-release:installation:install");
    public BindingScope {
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(owner, "owner");
        if (!PERMISSIONS.contains(permission)) throw new IllegalArgumentException("RELEASE_BINDING_PERMISSION_INVALID");
        if (owner.appId() != null && !owner.appId().equals(access.appId()))
            throw new IllegalArgumentException("RELEASE_BINDING_OWNER_APP_MISMATCH");
    }

    public Long resourceTenantId() { return owner.tenantId(); }

    public boolean allows(NativeMetadataOwner target) {
        Objects.requireNonNull(target, "target");
        return target.scope().equals(MetadataScope.GLOBAL) || access.appId().equals(target.appId())
                && (target.scope().equals(MetadataScope.APP) && !owner.scope().equals(MetadataScope.GLOBAL)
                || target.scope().equals(MetadataScope.TENANT) && owner.scope().equals(MetadataScope.TENANT) && owner.tenantId().equals(target.tenantId()));
    }
}
