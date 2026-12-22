package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;

public final class SandboxOperationEntityConverter {

    public SandboxOperationEntity toEntity(SandboxOperation aggregate) {
        SandboxOperationEntity entity = new SandboxOperationEntity();
        entity.id = aggregate.id();
        entity.tenantId = aggregate.scope().tenantId();
        entity.sourceAppId = aggregate.scope().sourceAppId();
        entity.sandboxId = aggregate.sandboxId();
        entity.operationType = aggregate.operationType().name();
        entity.status = aggregate.status().name();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.requestDigest = aggregate.canonicalRequestDigest();
        if (aggregate.origin() != null) {
            entity.requestedByType = aggregate.origin().actorType();
            entity.requestedById = aggregate.origin().actorId();
            entity.requestExecutionReference = aggregate.origin().executionReference();
            entity.requestReason = aggregate.origin().reason();
        }
        if (aggregate.error() != null) {
            entity.errorCode = aggregate.error().code();
            entity.errorCategory = aggregate.error().category().name();
            entity.errorMessage = aggregate.error().safeMessage();
            entity.errorRetryable = aggregate.error().retryableBeforeAccept();
        }
        entity.providerEffectPhase = aggregate.providerEffect().phase().name();
        entity.providerEffectReferenceDigest = aggregate.providerEffect().providerReferenceDigest();
        entity.providerEffectVersion = aggregate.providerEffect().version();
        entity.fencingToken = aggregate.fencingToken();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.updatedAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public SandboxOperationEntity toEntity(SandboxOperation aggregate, String requestJson) {
        SandboxOperationEntity entity = toEntity(aggregate);
        entity.requestJson = requestJson;
        return entity;
    }

    public SandboxOperation toAggregate(SandboxOperationEntity entity) {
        SandboxError error = entity.errorCode == null ? null : new SandboxError(
                entity.errorCode,
                SandboxErrorCategory.valueOf(entity.errorCategory),
                entity.errorMessage,
                Boolean.TRUE.equals(entity.errorRetryable)
        );
        SandboxOperation operation = SandboxOperation.reconstitute(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                SandboxOperationType.valueOf(entity.operationType),
                entity.requestDigest,
                entity.idempotencyKey,
                SandboxOperationStatus.valueOf(entity.status),
                error,
                new SandboxProviderEffectState(
                        SandboxProviderEffectPhase.valueOf(entity.providerEffectPhase),
                        entity.providerEffectReferenceDigest,
                        entity.providerEffectVersion
                ),
                java.util.Objects.requireNonNull(entity.fencingToken, "persisted fencingToken must not be null"),
                java.util.Objects.requireNonNull(entity.versionNo, "persisted versionNo must not be null"),
                entity.createdAt,
                entity.updatedAt
        );
        if (entity.requestedByType != null) {
            operation.recordOrigin(new SandboxOperationOrigin(entity.requestedByType, entity.requestedById,
                    entity.requestExecutionReference, entity.requestReason));
        }
        return operation;
    }
}
