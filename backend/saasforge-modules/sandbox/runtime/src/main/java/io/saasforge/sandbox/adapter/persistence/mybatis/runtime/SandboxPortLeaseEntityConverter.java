package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository.SandboxPortLeaseRecord;

public final class SandboxPortLeaseEntityConverter {

    public SandboxPortLeaseEntity toEntity(SandboxPortLeaseRecord record) {
        SandboxPortLeaseEntity entity = new SandboxPortLeaseEntity();
        entity.id = record.id();
        entity.tenantId = record.scope().tenantId();
        entity.sourceAppId = record.scope().sourceAppId();
        entity.sandboxId = record.sandboxId();
        entity.operationId = record.operationId();
        entity.providerCode = record.providerCode();
        entity.providerBindingDigest = record.providerBindingDigest();
        entity.providerSessionDigest = record.providerSessionDigest();
        entity.providerSessionVersion = record.providerSessionVersion();
        entity.leaseId = record.leaseId();
        entity.targetPayload = record.targetPayload();
        entity.expiresAt = record.expiresAt();
        entity.revokedAt = record.revokedAt();
        entity.createdAt = record.createdAt();
        entity.updatedAt = record.updatedAt();
        entity.versionNo = record.versionNo();
        return entity;
    }

    public SandboxPortLeaseRecord toRecord(SandboxPortLeaseEntity entity) {
        return new SandboxPortLeaseRecord(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                entity.operationId,
                entity.providerCode,
                entity.providerBindingDigest,
                entity.providerSessionDigest,
                entity.providerSessionVersion,
                entity.leaseId,
                entity.targetPayload,
                entity.expiresAt,
                entity.revokedAt,
                entity.createdAt,
                entity.updatedAt,
                entity.versionNo
        );
    }
}
