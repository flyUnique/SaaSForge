package io.saasforge.bi.adapter.iam;

import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.iam.application.IamPermissionCatalog;

import java.util.Objects;

public final class IamBiPermissionCatalogAdapter implements BiPermissionCatalogPort {

    private final IamPermissionCatalog catalog;

    public IamBiPermissionCatalogAdapter(IamPermissionCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
    }

    @Override
    public boolean isEnabled(Long appId, String permissionCode) {
        return catalog.isEnabledForApp(appId, permissionCode);
    }
}
