package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;

import java.util.Objects;

public class IamUserTenantEntityConverter {

    public IamUserTenantEntity toEntity(IamUserTenant membership) {
        Objects.requireNonNull(membership, "membership must not be null");
        IamUserTenantEntity entity = new IamUserTenantEntity();
        entity.setId(membership.membershipId());
        entity.setUserId(membership.userId());
        entity.setTenantId(membership.tenantId());
        entity.setStatus(membership.status().name());
        entity.setCreatedAt(membership.createdAt());
        entity.setUpdatedAt(membership.updatedAt());
        return entity;
    }

    public IamUserTenant toDomain(IamUserTenantEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamUserTenant(
                entity.getId(),
                entity.getUserId(),
                entity.getTenantId(),
                IamUserTenantStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
