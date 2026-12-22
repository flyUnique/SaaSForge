package io.saasforge.iam.adapter.persistence.mybatis.permission;

import io.saasforge.iam.application.IamPermissionCatalog;

import java.util.Objects;

public final class MybatisIamPermissionCatalog implements IamPermissionCatalog {

    private final IamPermissionMapper mapper;

    public MybatisIamPermissionCatalog(IamPermissionMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public boolean isEnabledForApp(Long appId, String permissionCode) {
        if (appId == null || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        return mapper.existsActiveForApp(appId, permissionCode.trim());
    }
}
