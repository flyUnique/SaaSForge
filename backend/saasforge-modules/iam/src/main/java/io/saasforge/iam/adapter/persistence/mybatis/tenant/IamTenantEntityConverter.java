package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;

import java.util.Objects;

public class IamTenantEntityConverter {

    public IamTenantEntity toEntity(IamTenant tenant) {
        Objects.requireNonNull(tenant, "tenant must not be null");
        IamTenantEntity entity = new IamTenantEntity();
        entity.setId(tenant.tenantId());
        entity.setTenantCode(tenant.tenantCode());
        entity.setTenantName(tenant.tenantName());
        entity.setTenantType(tenant.tenantType().name());
        entity.setStatus(tenant.status().name());
        entity.setIsolationMode(tenant.isolationMode().name());
        entity.setCreatedAt(tenant.createdAt());
        entity.setUpdatedAt(tenant.updatedAt());
        return entity;
    }

    public IamTenant toDomain(IamTenantEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamTenant(
                entity.getId(),
                entity.getTenantCode(),
                entity.getTenantName(),
                IamTenantType.valueOf(entity.getTenantType()),
                IamTenantStatus.valueOf(entity.getStatus()),
                IamTenantIsolationMode.valueOf(entity.getIsolationMode()),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
