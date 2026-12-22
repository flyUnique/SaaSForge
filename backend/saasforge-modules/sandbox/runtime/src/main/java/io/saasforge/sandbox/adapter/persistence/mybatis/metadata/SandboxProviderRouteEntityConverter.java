package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;


import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;

public final class SandboxProviderRouteEntityConverter {

    public SandboxProviderRouteEntity toEntity(SandboxProviderRoute aggregate) {
        SandboxProviderRouteEntity entity = new SandboxProviderRouteEntity();
        entity.setId(aggregate.id());
        entity.setMetadataScope(aggregate.scope().type().name());
        entity.setAppId(appId(aggregate.scope()));
        entity.setCode(aggregate.code());
        entity.setRouteVersion(aggregate.version());
        entity.setTemplateScope(aggregate.templateScope().type().name());
        entity.setTemplateAppId(appId(aggregate.templateScope()));
        entity.setTemplateCode(aggregate.templateCode());
        entity.setTemplateVersion(aggregate.templateVersion());
        entity.setTemplateDigest(aggregate.templateDigest());
        entity.setProviderCode(aggregate.providerCode());
        entity.setProtocolVersion(aggregate.protocolVersion());
        entity.setRouteDigest(aggregate.digest());
        entity.setRouteSnapshot(aggregate.routeSnapshot());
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

    public SandboxProviderRoute toAggregate(SandboxProviderRouteEntity entity) {
        return new SandboxProviderRoute(
                entity.getId(),
                scope(entity.getMetadataScope(), entity.getAppId()),
                entity.getCode(),
                entity.getRouteVersion(),
                scope(entity.getTemplateScope(), entity.getTemplateAppId()),
                entity.getTemplateCode(),
                entity.getTemplateVersion(),
                entity.getTemplateDigest(),
                entity.getProviderCode(),
                entity.getProtocolVersion(),
                entity.getRouteDigest(),
                entity.getRouteSnapshot(),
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
