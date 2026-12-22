package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;


import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;

public final class SandboxTemplateEntityConverter {

    public SandboxTemplateEntity toEntity(SandboxTemplate aggregate) {
        SandboxTemplateEntity entity = new SandboxTemplateEntity();
        entity.setId(aggregate.id());
        entity.setMetadataScope(aggregate.scope().type().name());
        entity.setAppId(appId(aggregate.scope()));
        entity.setCode(aggregate.code());
        entity.setTemplateVersion(aggregate.version());
        entity.setDigest(aggregate.digest());
        entity.setTemplateSnapshot(aggregate.templateSnapshot());
        entity.setEnabled(aggregate.enabled());
        entity.setPublishedAt(aggregate.publishedAt());
        entity.setCreatedAt(aggregate.publishedAt());
        entity.setUpdatedAt(aggregate.publishedAt());
        entity.setCreatedByType(PrincipalType.SYSTEM.name());
        entity.setCreatedById(null);
        entity.setUpdatedByType(PrincipalType.SYSTEM.name());
        entity.setUpdatedById(null);
        entity.setVersionNo(0L);
        return entity;
    }

    public SandboxTemplate toAggregate(SandboxTemplateEntity entity) {
        return new SandboxTemplate(
                entity.getId(),
                scope(entity.getMetadataScope(), entity.getAppId()),
                entity.getCode(),
                entity.getTemplateVersion(),
                entity.getDigest(),
                entity.getTemplateSnapshot(),
                Boolean.TRUE.equals(entity.getEnabled()),
                entity.getPublishedAt() == null ? Instant.EPOCH : entity.getPublishedAt()
        );
    }

    private static Long appId(SandboxMetadataScope scope) {
        return scope.type() == MetadataScope.APP ? ((SandboxAppMetadataScope) scope).appId() : null;
    }

    private static SandboxMetadataScope scope(String scope, Long appId) {
        new io.saasforge.metadata.MetadataOwner(MetadataScope.valueOf(scope), appId, null)
                .requireSupported(java.util.Set.of(MetadataScope.GLOBAL, MetadataScope.APP));
        if (MetadataScope.GLOBAL.name().equals(scope)) {
            return new SandboxGlobalMetadataScope();
        }
        return new SandboxAppMetadataScope(appId);
    }
}
