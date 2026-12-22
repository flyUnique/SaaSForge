package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.core.AiPromptTemplate;

import java.util.Objects;

public final class AiPromptTemplateEntityConverter {

    public AiPromptTemplateEntity toEntity(AiPromptTemplate value) {
        Objects.requireNonNull(value, "value must not be null");
        AiPromptTemplateEntity entity = new AiPromptTemplateEntity();
        entity.id = value.id();
        entity.appId = value.appId();
        entity.tenantId = value.tenantId();
        entity.useCaseCode = value.useCaseCode();
        entity.templateVersion = value.templateVersion();
        entity.systemPromptTemplate = value.systemPromptTemplate();
        entity.userPromptTemplate = value.userPromptTemplate();
        entity.variableSchemaJson = value.variableSchemaJson();
        entity.outputJsonSchema = value.outputJsonSchema();
        entity.temperature = value.temperature();
        entity.maxOutputTokens = value.maxOutputTokens();
        entity.status = value.status().name();
        entity.createdBy = value.createdBy();
        entity.updatedBy = value.updatedBy();
        entity.createdAt = value.createdAt();
        entity.updatedAt = value.updatedAt();
        entity.versionNo = value.versionNo();
        return entity;
    }

    public AiPromptTemplate toDomain(AiPromptTemplateEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new AiPromptTemplate(entity.id,
                entity.appId, entity.tenantId, entity.useCaseCode, entity.templateVersion,
                entity.systemPromptTemplate, entity.userPromptTemplate,
                entity.variableSchemaJson, entity.outputJsonSchema, entity.temperature,
                entity.maxOutputTokens, AiPromptTemplate.Status.valueOf(entity.status),
                entity.createdBy,
                entity.updatedBy,
                entity.createdAt, entity.updatedAt, entity.versionNo
        );
    }
}
