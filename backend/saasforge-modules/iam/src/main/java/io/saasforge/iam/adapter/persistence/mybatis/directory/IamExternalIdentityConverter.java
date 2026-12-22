package io.saasforge.iam.adapter.persistence.mybatis.directory;

import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;

public final class IamExternalIdentityConverter {
    public IamExternalIdentityEntity toEntity(IamExternalIdentity identity) {
        var entity = new IamExternalIdentityEntity();
        entity.setId(identity.identityId());
        entity.setTenantId(identity.tenantId());
        entity.setAuthenticationVersion(identity.authenticationVersion());
        entity.setUserId(identity.userId());
        entity.setSourceCode(identity.sourceKey().sourceCode());
        entity.setEnterpriseNamespace(identity.sourceKey().enterpriseNamespace());
        entity.setExternalUserUuid(identity.externalUuid());
        entity.setDingUserId(identity.dingUserId());
        entity.setUnionId(identity.unionId());
        entity.setReportedUpdateTime(identity.reportedUpdateTime());
        entity.setStatus(identity.status().name());
        entity.setBindingStatus(identity.userId() == null ? "UNBOUND" : "BOUND");
        entity.setMaintenanceMode(identity.mode().name());
        entity.setLastSyncRunId(identity.lastSyncRunId());
        if (identity.boundBy() != null) {
            entity.setBoundByType(identity.boundBy().type().name());
            entity.setBoundById(identity.boundBy().id());
            entity.setBoundExecutionReference(identity.boundBy().executionReference());
        }
        entity.setBoundAt(identity.boundAt());
        entity.setUnboundBy(identity.unboundBy());
        entity.setUnboundAt(identity.unboundAt());
        entity.setCreatedByType(identity.createdBy().type().name());
        entity.setCreatedById(identity.createdBy().id());
        entity.setCreatedExecutionReference(identity.createdBy().executionReference());
        entity.setUpdatedByType(identity.updatedBy().type().name());
        entity.setUpdatedById(identity.updatedBy().id());
        entity.setUpdatedExecutionReference(identity.updatedBy().executionReference());
        entity.setCreatedAt(identity.createdAt());
        entity.setUpdatedAt(identity.updatedAt());
        entity.setVersionNo(identity.versionNo());
        return entity;
    }

    public IamExternalIdentity toDomain(IamExternalIdentityEntity entity) {
        return new IamExternalIdentity(entity.getId(), entity.getTenantId(),
                new DirectorySourceKey(entity.getSourceCode(), entity.getEnterpriseNamespace()),
                entity.getExternalUserUuid(), entity.getUserId(), entity.getDingUserId(), entity.getUnionId(),
                entity.getReportedUpdateTime(), IamExternalIdentity.Status.valueOf(entity.getStatus()),
                IamExternalIdentity.Mode.valueOf(entity.getMaintenanceMode()), entity.getLastSyncRunId(),
                entity.getBoundByType() == null ? null : actor(entity.getBoundByType(), entity.getBoundById(), entity.getBoundExecutionReference()),
                entity.getBoundAt(), entity.getUnboundBy(), entity.getUnboundAt(),
                actor(entity.getCreatedByType(), entity.getCreatedById(), entity.getCreatedExecutionReference()),
                actor(entity.getUpdatedByType(), entity.getUpdatedById(), entity.getUpdatedExecutionReference()),
                entity.getCreatedAt(), entity.getUpdatedAt(), entity.getVersionNo(), entity.getAuthenticationVersion());
    }

    private static MetadataMaintenanceActor actor(String type, Long id, String reference) {
        return new MetadataMaintenanceActor(PrincipalType.valueOf(type), id, reference);
    }
}
