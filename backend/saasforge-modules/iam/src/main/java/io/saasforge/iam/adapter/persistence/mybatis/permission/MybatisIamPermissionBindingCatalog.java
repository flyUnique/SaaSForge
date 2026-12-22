package io.saasforge.iam.adapter.persistence.mybatis.permission;

import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisIamPermissionBindingCatalog implements IamPermissionBindingCatalog {
    private final IamPermissionMapper mapper;
    public MybatisIamPermissionBindingCatalog(IamPermissionMapper mapper) { this.mapper = Objects.requireNonNull(mapper); }

    @Override public Optional<Definition> findExact(NativeMetadataOwner owner, String code) {
        Objects.requireNonNull(owner);
        if (code == null || code.isBlank() || code.length() > 256) throw new IllegalArgumentException("invalid permission code");
        return Optional.ofNullable(mapper.selectExactBindingDefinition(owner.scope().name(), owner.appId(), owner.tenantId(), code)).map(MybatisIamPermissionBindingCatalog::definition);
    }

    @Override public List<Definition> pageVisible(Long appId, Long tenantId, int offset, int limit, String search) {
        if (appId == null || appId <= 0 || tenantId != null && tenantId <= 0 || offset < 0 || limit < 1 || limit > 100
                || search == null || search.length() > 256) throw new IllegalArgumentException("invalid permission candidate page");
        return mapper.selectBindingCandidates(appId, tenantId, offset, limit, search).stream().map(MybatisIamPermissionBindingCatalog::definition).toList();
    }

    private static Definition definition(IamPermissionEntity entity) {
        return new Definition(new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(entity.getMetadataScope()), entity.getAppId(), entity.getTenantId()),
                entity.getId(), entity.getPermissionCode(), entity.getPermissionName(), entity.getResourceCode(), entity.getActionCode(),
                entity.getPermissionType(), entity.getStatus(), Boolean.TRUE.equals(entity.getApiKeyEnabled()), entity.getApiKeyRiskLevel(), entity.getUpdatedAt());
    }
}
