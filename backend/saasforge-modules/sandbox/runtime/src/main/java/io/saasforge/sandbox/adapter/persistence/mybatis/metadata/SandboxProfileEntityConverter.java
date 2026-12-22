package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.PrincipalType;

import java.time.Duration;
import java.time.Instant;

public final class SandboxProfileEntityConverter {

    public SandboxProfileEntity toEntity(SandboxProfile aggregate) {
        SandboxProfileEntity entity = new SandboxProfileEntity();
        entity.setId(aggregate.id());
        entity.setMetadataScope(aggregate.scope().type().name());
        entity.setAppId(appId(aggregate.scope()));
        entity.setCode(aggregate.code());
        entity.setProfileVersion(aggregate.version());
        entity.setDigest(aggregate.digest());
        entity.setTtlSeconds(aggregate.ttl().toSeconds());
        entity.setNetworkAllowed(aggregate.networkAllowed());
        entity.setBackgroundProcessAllowed(aggregate.backgroundProcessAllowed());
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

    public SandboxProfile toAggregate(SandboxProfileEntity entity) {
        return new SandboxProfile(
                entity.getId(),
                scope(entity.getMetadataScope(), entity.getAppId()),
                entity.getCode(),
                entity.getProfileVersion(),
                entity.getDigest(),
                Duration.ofSeconds(entity.getTtlSeconds()),
                Boolean.TRUE.equals(entity.getNetworkAllowed()),
                Boolean.TRUE.equals(entity.getBackgroundProcessAllowed()),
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
