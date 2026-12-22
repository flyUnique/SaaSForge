package io.saasforge.ai.core;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record AiPromptTemplate(
        Long id,
        Long appId,
        Long tenantId,
        String useCaseCode,
        int templateVersion,
        String systemPromptTemplate,
        String userPromptTemplate,
        String variableSchemaJson,
        String outputJsonSchema,
        BigDecimal temperature,
        int maxOutputTokens,
        Status status,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo
) {

    public AiPromptTemplate retire(Long actorId,Instant now) {
        if(status!=Status.ACTIVE) throw new IllegalStateException("Only an ACTIVE prompt can be retired");
        return new AiPromptTemplate(id,appId,tenantId,useCaseCode,templateVersion,systemPromptTemplate,userPromptTemplate,variableSchemaJson,outputJsonSchema,
                temperature,maxOutputTokens,Status.RETIRED,createdBy,actorId,createdAt,now,versionNo);
    }

    public AiPromptTemplate {
        Objects.requireNonNull(id, "id must not be null");
        if (id <= 0) throw new IllegalArgumentException("id must be positive");
        Objects.requireNonNull(appId, "appId must not be null");
        if (appId <= 0 || (tenantId != null && tenantId <= 0)) {
            throw new IllegalArgumentException("App and tenant IDs must be positive");
        }
        useCaseCode = requireText(useCaseCode, "useCaseCode");
        if (templateVersion < 1) {
            throw new IllegalArgumentException("templateVersion must be at least 1");
        }
        systemPromptTemplate = requireText(systemPromptTemplate, "systemPromptTemplate");
        userPromptTemplate = requireText(userPromptTemplate, "userPromptTemplate");
        variableSchemaJson = requireText(variableSchemaJson, "variableSchemaJson");
        outputJsonSchema = requireText(outputJsonSchema, "outputJsonSchema");
        Objects.requireNonNull(temperature, "temperature must not be null");
        if (temperature.compareTo(BigDecimal.ZERO) < 0 || temperature.compareTo(new BigDecimal("2")) > 0) {
            throw new IllegalArgumentException("temperature must be between 0 and 2");
        }
        if (maxOutputTokens < 1) {
            throw new IllegalArgumentException("maxOutputTokens must be at least 1");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
        Objects.requireNonNull(updatedBy, "updatedBy must not be null");
        if (createdBy <= 0 || updatedBy <= 0) {
            throw new IllegalArgumentException("Configuration actors must be positive SYS_USER IDs");
        }
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    public enum Status {
        DRAFT,
        ACTIVE,
        RETIRED
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
