package io.saasforge.iam.application;

public interface IamPermissionCatalog {

    boolean isEnabledForApp(Long appId, String permissionCode);
}
