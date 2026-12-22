package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

public final class SandboxProcessEntityConverter {

    public SandboxProcessEntity toEntity(SandboxProcess aggregate) {
        SandboxProcessEntity entity = new SandboxProcessEntity();
        entity.id = aggregate.id();
        entity.tenantId = aggregate.scope().tenantId();
        entity.sourceAppId = aggregate.scope().sourceAppId();
        entity.sandboxId = aggregate.sandboxId();
        entity.operationId = aggregate.operationId();
        entity.providerBindingDigest = aggregate.providerBindingDigest();
        entity.providerProcessId = aggregate.providerProcessId().orElse(null);
        entity.status = aggregate.status().name();
        entity.exitCode = aggregate.exitCode().orElse(null);
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.updatedAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public SandboxProcess toAggregate(SandboxProcessEntity entity) {
        return SandboxProcess.reconstitute(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                entity.operationId,
                entity.providerBindingDigest,
                entity.providerProcessId,
                SandboxProcessStatus.valueOf(entity.status),
                entity.exitCode,
                entity.createdAt,
                entity.updatedAt,
                java.util.Objects.requireNonNull(entity.versionNo, "persisted versionNo must not be null")
        );
    }
}
