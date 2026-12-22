package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository.SandboxEventRecord;

public final class SandboxEventEntityConverter {

    public SandboxEventEntity toEntity(SandboxEventRecord record) {
        SandboxEventEntity entity = new SandboxEventEntity();
        entity.id = record.id();
        entity.tenantId = record.scope().tenantId();
        entity.sourceAppId = record.scope().sourceAppId();
        entity.sandboxId = record.sandboxId();
        entity.sequenceNo = record.sequence();
        entity.providerEventId = record.providerEventId();
        entity.canonicalEventDigest = record.canonicalEventDigest();
        entity.operationId = record.operationId();
        entity.operationType = record.operationType().name();
        entity.preparedBindingDigest = record.preparedBindingDigest();
        entity.capabilityNonceDigest = record.capabilityNonceDigest();
        entity.fencingToken = record.fencingToken();
        entity.payloadJson = record.payloadJson();
        entity.createdAt = record.createdAt();
        return entity;
    }

    public SandboxEventRecord toRecord(SandboxEventEntity entity) {
        return new SandboxEventRecord(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                entity.sequenceNo,
                entity.providerEventId,
                entity.canonicalEventDigest,
                entity.operationId,
                SandboxOperationType.valueOf(entity.operationType),
                entity.preparedBindingDigest,
                entity.capabilityNonceDigest,
                entity.fencingToken,
                entity.payloadJson,
                entity.createdAt
        );
    }
}
