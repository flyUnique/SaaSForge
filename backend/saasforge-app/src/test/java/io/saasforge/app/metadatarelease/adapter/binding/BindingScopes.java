package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

/** Existing native resolver tests declare their exact owner explicitly. Multi-tenant tests select distinct targets. */
final class BindingScopes {
    private BindingScopes() { }
    static BindingScope app(ReleaseAccess access) {
        return new BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), EnvironmentBindingService.BIND_PERMISSION);
    }
    static BindingScope tenant(ReleaseAccess access) {
        return new BindingScope(access, new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), access.operationTenantId()), EnvironmentBindingService.BIND_PERMISSION);
    }
}
