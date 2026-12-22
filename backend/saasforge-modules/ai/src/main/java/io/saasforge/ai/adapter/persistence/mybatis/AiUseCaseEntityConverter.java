package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiUseCase;

import java.util.Objects;

public final class AiUseCaseEntityConverter {

    public AiUseCaseEntity toEntity(AiUseCase value) {
        Objects.requireNonNull(value, "value must not be null");
        AiUseCaseEntity entity = new AiUseCaseEntity();
        entity.id = value.id();
        entity.appId = value.appId();
        entity.tenantId = value.tenantId();
        entity.useCaseCode = value.useCaseCode();
        entity.executionMode = value.executionMode().name();
        entity.allowRawInput = value.allowRawInput();
        entity.requiredSensitivePermission = value.requiredSensitivePermission();
        entity.modelProfileCode = value.modelProfileCode();
        entity.activeTemplateVersion = value.activeTemplateVersion();
        entity.enabled = value.enabled();
        entity.createdBy = value.createdBy();
        entity.updatedBy = value.updatedBy();
        entity.createdAt = value.createdAt();
        entity.updatedAt = value.updatedAt();
        entity.versionNo = value.versionNo();
        return entity;
    }

    public AiUseCase toDomain(AiUseCaseEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new AiUseCase(entity.id, entity.appId,
                entity.tenantId,
                entity.useCaseCode,
                AiExecutionMode.valueOf(entity.executionMode),
                entity.allowRawInput,
                entity.requiredSensitivePermission,
                entity.modelProfileCode,
                entity.activeTemplateVersion,
                entity.enabled,
                entity.createdBy,
                entity.updatedBy,
                entity.createdAt,
                entity.updatedAt,
                entity.versionNo);
    }
}
