package io.saasforge.iam.adapter.persistence.mybatis.app;

import io.saasforge.iam.core.app.IamApp;

import java.util.Objects;

public class IamAppEntityConverter {

    public IamApp toDomain(IamAppEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamApp(
                entity.getId(),
                entity.getAppCode(),
                entity.getAppName(),
                entity.getStatus()
        );
    }
}
