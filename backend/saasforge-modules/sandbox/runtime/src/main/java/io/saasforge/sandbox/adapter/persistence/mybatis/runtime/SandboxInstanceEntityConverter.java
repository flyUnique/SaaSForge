package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

public final class SandboxInstanceEntityConverter {

    public SandboxInstanceEntity toEntity(SandboxInstance aggregate) {
        SandboxInstanceEntity entity = new SandboxInstanceEntity();
        entity.id = aggregate.id();
        entity.tenantId = aggregate.scope().tenantId();
        entity.sourceAppId = aggregate.scope().sourceAppId();
        entity.ownerType = aggregate.ownerType();
        entity.ownerRef = aggregate.ownerRef();
        entity.templateCode = aggregate.templateCode();
        entity.templateVersion = aggregate.templateVersion();
        entity.templateDigest = aggregate.templateDigest();
        entity.profileCode = aggregate.profileCode();
        entity.profileVersion = aggregate.profileVersion();
        entity.profileDigest = aggregate.profileDigest();
        entity.providerCode = aggregate.providerCode();
        entity.protocolVersion = aggregate.protocolVersion();
        entity.providerRouteDigest = aggregate.providerRouteDigest();
        entity.providerRouteSnapshot = aggregate.providerRouteSnapshot();
        entity.providerBindingFormat = aggregate.providerBindingFormat().orElse(null);
        entity.providerBindingPayload = aggregate.providerBindingPayload().orElse(null);
        entity.providerBindingDigest = aggregate.providerBindingDigest();
        entity.providerBindingPreparedAt = aggregate.providerBindingPreparedAt().orElse(null);
        entity.providerScopeTag = aggregate.providerScopeTag().orElse(null);
        entity.providerInstanceReference = aggregate.providerInstanceReference()
                .map(io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference::value)
                .orElse(null);
        entity.providerInstanceReferenceDigest = aggregate.providerInstanceReferenceDigest().orElse(null);
        entity.providerSessionFormat = aggregate.providerSessionFormat().orElse(null);
        entity.providerSessionDigest = aggregate.providerSessionDigest().orElse(null);
        entity.providerSessionPayload = aggregate.providerSessionPayload().orElse(null);
        entity.providerSessionVersion = aggregate.providerSessionVersion();
        entity.providerSessionFencingToken = aggregate.providerSessionFencingToken().orElse(null);
        entity.providerSessionExpiresAt = aggregate.providerSessionExpiresAt().orElse(null);
        entity.status = aggregate.status().name();
        entity.rotationReturnStatus = aggregate.rotationReturnStatus().map(Enum::name).orElse(null);
        entity.fencingToken = aggregate.fencingToken();
        entity.expiresAt = aggregate.expiresAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.updatedAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public SandboxInstance toAggregate(SandboxInstanceEntity entity) {
        return SandboxInstance.reconstitute(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.ownerType,
                entity.ownerRef,
                entity.templateCode,
                entity.templateVersion,
                entity.templateDigest,
                entity.profileCode,
                entity.profileVersion,
                entity.profileDigest,
                entity.providerCode,
                entity.protocolVersion,
                entity.providerRouteDigest,
                entity.providerRouteSnapshot,
                entity.providerBindingFormat,
                entity.providerBindingPayload,
                entity.providerBindingDigest,
                entity.providerBindingPreparedAt,
                entity.providerScopeTag,
                entity.providerInstanceReference,
                entity.providerInstanceReferenceDigest,
                entity.providerSessionFormat,
                entity.providerSessionDigest,
                entity.providerSessionPayload,
                java.util.Objects.requireNonNull(entity.providerSessionVersion, "persisted providerSessionVersion must not be null"),
                entity.providerSessionFencingToken,
                SandboxInstanceStatus.valueOf(entity.status),
                entity.rotationReturnStatus == null
                        ? null
                        : SandboxInstanceStatus.valueOf(entity.rotationReturnStatus),
                java.util.Objects.requireNonNull(entity.fencingToken, "persisted fencingToken must not be null"),
                java.util.Objects.requireNonNull(entity.versionNo, "persisted versionNo must not be null"),
                entity.expiresAt,
                entity.createdAt,
                entity.updatedAt,
                entity.providerSessionExpiresAt
        );
    }
}
