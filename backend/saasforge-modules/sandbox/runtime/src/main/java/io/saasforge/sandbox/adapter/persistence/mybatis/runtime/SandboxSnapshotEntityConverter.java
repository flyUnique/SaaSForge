package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxSnapshotRepository.SandboxSnapshotRecord;

public final class SandboxSnapshotEntityConverter {

    public SandboxSnapshotEntity toEntity(SandboxSnapshotRecord record) {
        SandboxSnapshotEntity entity = new SandboxSnapshotEntity();
        entity.id = record.id();
        entity.tenantId = record.scope().tenantId();
        entity.sourceAppId = record.scope().sourceAppId();
        entity.sandboxId = record.sandboxId();
        entity.operationId = record.operationId();
        entity.name = record.name();
        entity.providerSnapshotId = record.providerSnapshotId();
        entity.digest = record.digest();
        entity.status = record.status();
        entity.createdAt = record.createdAt();
        entity.updatedAt = record.updatedAt();
        entity.versionNo = record.versionNo();
        return entity;
    }

    public SandboxSnapshotRecord toRecord(SandboxSnapshotEntity entity) {
        return new SandboxSnapshotRecord(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                entity.operationId,
                entity.name,
                entity.providerSnapshotId,
                entity.digest,
                entity.status,
                entity.createdAt,
                entity.updatedAt,
                entity.versionNo
        );
    }
}
