package io.saasforge.iam.adapter.persistence.mybatis.app;

import io.saasforge.iam.core.app.IamTenantAppGrant;

import java.util.Objects;

public class IamTenantAppEntityConverter {

    public IamTenantAppGrant toGrant(IamTenantAppEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        Long versionNo = entity.getVersionNo();
        return new IamTenantAppGrant(
                entity.getId(),
                entity.getTenantId(),
                entity.getAppId(),
                entity.getStatus(),
                entity.getEnabledAt(),
                entity.getDisabledAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                versionNo == null ? 0L : versionNo
        );
    }
}
