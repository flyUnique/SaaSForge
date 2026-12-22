package io.saasforge.ai.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;

import java.util.Objects;

public final class AiInvocationEntityConverter {

    private final ObjectMapper objectMapper;

    public AiInvocationEntityConverter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public AiInvocationEntity toEntity(AiInvocation value) {
        Objects.requireNonNull(value, "value must not be null");
        AiInvocationEntity entity = new AiInvocationEntity();
        entity.id = value.id();
        entity.sourceAppId = value.sourceAppId();
        entity.tenantId = value.tenantId();
        entity.asyncJobId = value.asyncJobId();
        entity.invocationType = value.invocationType().name();
        entity.useCaseCode = value.useCaseCode();
        entity.bizType = value.bizType();
        entity.bizId = value.bizId();
        entity.templateVersion = value.templateVersion();
        entity.providerCode = value.providerCode();
        entity.modelName = value.modelName();
        entity.idempotencyKey = value.idempotencyKey();
        entity.status = value.status().name();
        entity.attemptCount = value.attemptCount();
        entity.leaseExpiresAt = value.leaseExpiresAt();
        entity.nextAttemptAt = value.nextAttemptAt();
        entity.lastAttemptAt = value.lastAttemptAt();
        writeStoredPayload(value.requestPayload(), true, entity);
        entity.requestRedactedAt = value.requestRedactedAt();
        writeStoredPayload(value.responsePayload(), false, entity);
        entity.responseRedactedAt = value.responseRedactedAt();
        entity.resultSummaryPayload = canonicalizeJson(value.resultSummaryPayload());
        entity.providerRequestId = value.providerRequestId();
        entity.providerErrorCode = value.providerErrorCode();
        entity.retentionExpiresAt = value.retentionExpiresAt();
        entity.createdAt = value.createdAt();
        entity.completedAt = value.completedAt();
        entity.updatedAt = value.updatedAt();
        entity.versionNo = value.versionNo();
        entity.expiredReclaimAllowed = value.expiredReclaimAllowed();
        return entity;
    }

    public AiInvocation toDomain(AiInvocationEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new AiInvocation(entity.id, entity.sourceAppId, entity.tenantId, entity.asyncJobId, AiInvocationType.valueOf(entity.invocationType), entity.useCaseCode, entity.bizType, entity.bizId, entity.templateVersion, entity.providerCode, entity.modelName, entity.idempotencyKey, AiInvocationStatus.valueOf(entity.status), entity.attemptCount, entity.leaseExpiresAt, entity.nextAttemptAt, entity.lastAttemptAt, readStoredPayload(
                        entity.requestPayload,
                        entity.requestDigest
                ), entity.requestRedactedAt, readStoredPayload(
                        entity.responsePayload,
                        entity.responseDigest
                ), entity.responseRedactedAt, entity.resultSummaryPayload, entity.providerRequestId, entity.providerErrorCode, entity.retentionExpiresAt, entity.createdAt, entity.completedAt, entity.updatedAt, entity.versionNo, entity.expiredReclaimAllowed);
    }

    private static void writeStoredPayload(AiStoredPayload payload, boolean request, AiInvocationEntity entity) {
        if (payload == null) {
            return;
        }
        String digest = payload.fingerprint() == null ? null : payload.fingerprint().digest();
        if (request) {
            entity.requestPayload = payload.payload();
            entity.requestDigest = digest;
        } else {
            entity.responsePayload = payload.payload();
            entity.responseDigest = digest;
        }
    }

    private static AiStoredPayload readStoredPayload(String payload, String digest) {
        if (payload == null && digest == null) {
            return null;
        }
        return new AiStoredPayload(payload, new AiPayloadDigest(digest));
    }

    private String canonicalizeJson(String payload) {
        try {
            return objectMapper.writeValueAsString(objectMapper.readTree(payload));
        } catch (Exception ex) {
            throw new IllegalArgumentException("resultSummaryPayload must be valid JSON");
        }
    }
}
