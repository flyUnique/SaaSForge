package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxOperationResultRecord;

public final class SandboxOperationResultEntityConverter {

    public SandboxOperationResultEntity toEntity(Long id, SandboxOperationResultRecord record) {
        SandboxOperationResultEntity entity = new SandboxOperationResultEntity();
        entity.id = id;
        entity.tenantId = record.scope().tenantId();
        entity.sourceAppId = record.scope().sourceAppId();
        entity.sandboxId = record.sandboxId();
        entity.operationId = record.operationId();
        entity.processId = record.processId();
        entity.operationType = record.operationType().name();
        entity.payloadKind = record.payloadKind();
        entity.payloadDigest = record.payloadDigest();
        entity.payloadJson = record.payloadJson();
        entity.createdAt = record.createdAt();
        return entity;
    }

    public SandboxOperationResultRecord toRecord(SandboxOperationResultEntity entity) {
        if (entity == null) {
            return null;
        }
        return new SandboxOperationResultRecord(
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                entity.operationId,
                entity.processId,
                SandboxOperationType.valueOf(entity.operationType),
                entity.payloadKind,
                entity.payloadDigest,
                entity.payloadJson,
                entity.createdAt
        );
    }
}
