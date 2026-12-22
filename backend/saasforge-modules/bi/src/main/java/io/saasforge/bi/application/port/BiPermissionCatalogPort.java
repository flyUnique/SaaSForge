package io.saasforge.bi.application.port;

public interface BiPermissionCatalogPort {

    boolean isEnabled(Long appId, String permissionCode);
}
