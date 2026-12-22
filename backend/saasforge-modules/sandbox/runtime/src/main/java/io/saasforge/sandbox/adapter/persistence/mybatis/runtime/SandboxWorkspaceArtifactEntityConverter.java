package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

public final class SandboxWorkspaceArtifactEntityConverter {

    public SandboxWorkspaceArtifactEntity toEntity(SandboxWorkspaceArtifactRecord record) {
        SandboxWorkspaceArtifactEntity entity = new SandboxWorkspaceArtifactEntity();
        entity.id = record.id();
        entity.tenantId = record.scope().tenantId();
        entity.sourceAppId = record.scope().sourceAppId();
        entity.sandboxId = record.sandboxId();
        entity.operationId = record.operationId();
        entity.role = record.role();
        entity.workspacePath = record.workspacePath().value();
        entity.fileCode = record.fileCode();
        entity.contentType = record.contentType();
        entity.sizeBytes = record.sizeBytes();
        entity.digest = record.digest();
        entity.createdAt = record.createdAt();
        entity.versionNo = 0L;
        return entity;
    }

    public SandboxWorkspaceArtifactRecord toRecord(SandboxWorkspaceArtifactEntity entity) {
        return new SandboxWorkspaceArtifactRecord(
                entity.id,
                new SandboxRuntimeScope(entity.tenantId, entity.sourceAppId),
                entity.sandboxId,
                entity.operationId,
                entity.role,
                new SandboxWorkspacePath(entity.workspacePath),
                entity.fileCode,
                entity.contentType,
                entity.sizeBytes,
                entity.digest,
                entity.createdAt
        );
    }
}
