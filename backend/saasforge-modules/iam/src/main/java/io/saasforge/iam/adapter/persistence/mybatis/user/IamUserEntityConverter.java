package io.saasforge.iam.adapter.persistence.mybatis.user;

import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;

import java.util.Objects;

public class IamUserEntityConverter {

    public IamUserEntity toEntity(IamUser user) {
        Objects.requireNonNull(user, "user must not be null");
        IamUserEntity entity = new IamUserEntity();
        entity.setId(user.userId());
        entity.setUserType(user.userType().name());
        entity.setUsername(user.username());
        entity.setMobile(user.mobile());
        entity.setEmail(user.email());
        entity.setPasswordHash(user.passwordHash());
        entity.setDisplayName(user.displayName());
        entity.setStatus(user.status().name());
        entity.setMfaEnabled(user.mfaEnabled());
        entity.setLastLoginAt(user.lastLoginAt());
        entity.setCreatedAt(user.createdAt());
        entity.setUpdatedAt(user.updatedAt());
        entity.setCreatedByType(user.createdBy().type().name());
        entity.setCreatedById(user.createdBy().id());
        entity.setCreatedExecutionReference(user.createdBy().executionReference());
        entity.setUpdatedByType(user.updatedBy().type().name());
        entity.setUpdatedById(user.updatedBy().id());
        entity.setUpdatedExecutionReference(user.updatedBy().executionReference());
        entity.setVersionNo(user.versionNo());
        return entity;
    }

    public IamUser toDomain(IamUserEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamUser(
                entity.getId(),
                IamUserType.valueOf(entity.getUserType()),
                entity.getUsername(),
                entity.getMobile(),
                entity.getEmail(),
                entity.getPasswordHash(),
                entity.getDisplayName(),
                IamUserStatus.valueOf(entity.getStatus()),
                entity.isMfaEnabled(),
                entity.getLastLoginAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getCreatedByType()),
                        entity.getCreatedById(), entity.getCreatedExecutionReference()),
                new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getUpdatedByType()),
                        entity.getUpdatedById(), entity.getUpdatedExecutionReference()),
                entity.getVersionNo()
        );
    }
}
