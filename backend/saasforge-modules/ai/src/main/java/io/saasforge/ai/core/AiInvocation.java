package io.saasforge.ai.core;

import java.time.Instant;
import java.util.Objects;

public record AiInvocation(
        Long id,
        Long sourceAppId,
        Long tenantId,
        Long asyncJobId,
        AiInvocationType invocationType,
        String useCaseCode,
        String bizType,
        String bizId,
        Integer templateVersion,
        String providerCode,
        String modelName,
        String idempotencyKey,
        AiInvocationStatus status,
        int attemptCount,
        Instant leaseExpiresAt,
        Instant nextAttemptAt,
        Instant lastAttemptAt,
        AiStoredPayload requestPayload,
        Instant requestRedactedAt,
        AiStoredPayload responsePayload,
        Instant responseRedactedAt,
        String resultSummaryPayload,
        String providerRequestId,
        String providerErrorCode,
        Instant retentionExpiresAt,
        Instant createdAt,
        Instant completedAt,
        Instant updatedAt,
        Long versionNo,
        boolean expiredReclaimAllowed
) {

    public AiInvocation {
        requirePositive(sourceAppId, "sourceAppId");
        requirePositive(tenantId, "tenantId");
        requirePositive(id, "id");
        Objects.requireNonNull(retentionExpiresAt, "retentionExpiresAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(invocationType, "invocationType must not be null");
        useCaseCode = normalize(useCaseCode);
        bizType = normalize(bizType);
        bizId = normalize(bizId);
        if ((bizType == null) != (bizId == null)) {
            throw new IllegalArgumentException("bizType and bizId must be supplied together");
        }
        if (invocationType == AiInvocationType.STRUCTURED_USE_CASE) {
            if (useCaseCode == null) {
                throw new IllegalArgumentException("useCaseCode must not be blank for structured use cases");
            }
            if (templateVersion == null || templateVersion < 1) {
                throw new IllegalArgumentException("templateVersion must be at least 1");
            }
        } else if (useCaseCode != null || templateVersion != null) {
            throw new IllegalArgumentException("useCaseCode and templateVersion must be null for agent model turns");
        }
        providerCode = requireText(providerCode, "providerCode");
        modelName = requireText(modelName, "modelName");
        idempotencyKey = normalize(idempotencyKey);
        Objects.requireNonNull(status, "status must not be null");
        if (attemptCount < 0) {
            throw new IllegalArgumentException("attemptCount must not be negative");
        }
        if (status == AiInvocationStatus.RUNNING && leaseExpiresAt == null) {
            throw new IllegalArgumentException("leaseExpiresAt must not be null while invocation is running");
        }
        if (status != AiInvocationStatus.RUNNING && leaseExpiresAt != null) {
            throw new IllegalArgumentException("leaseExpiresAt must be null unless invocation is running");
        }
        if ((status == AiInvocationStatus.SUCCEEDED || status == AiInvocationStatus.FAILED) && completedAt == null) {
            throw new IllegalArgumentException("completedAt must not be null for terminal invocations");
        }
        if ((status == AiInvocationStatus.PENDING || status == AiInvocationStatus.RUNNING) && completedAt != null) {
            throw new IllegalArgumentException("completedAt must be null for non-terminal invocations");
        }
        resultSummaryPayload = resultSummaryPayload == null || resultSummaryPayload.isBlank() ? "{}" : resultSummaryPayload;
        providerRequestId = normalize(providerRequestId);
        providerErrorCode = normalize(providerErrorCode);
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (versionNo != null && versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    public boolean hasRetainedRequest() {
        return requestPayload != null && requestPayload.payload() != null && requestRedactedAt == null;
    }

    public AiInvocation withRetentionExpiresAt(Instant expiresAt, Instant now) {
        return new AiInvocation(id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId,
                templateVersion, providerCode, modelName, idempotencyKey, status, attemptCount, leaseExpiresAt,
                nextAttemptAt, lastAttemptAt, requestPayload, requestRedactedAt, responsePayload, responseRedactedAt,
                resultSummaryPayload, providerRequestId, providerErrorCode, expiresAt, createdAt, completedAt, now,
                versionNo, expiredReclaimAllowed);
    }

    public boolean hasRetainedResult() {
        return responsePayload != null && responsePayload.payload() != null && responseRedactedAt == null;
    }

    /** Dispatch safety may tighten, never relax, across attempts and lifecycle copies. */
    public AiInvocation withExpiredReclaimAllowed(boolean allowed, Instant now) {
        return new AiInvocation(id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId, templateVersion, providerCode, modelName, idempotencyKey, status, attemptCount, leaseExpiresAt, nextAttemptAt, lastAttemptAt, requestPayload, requestRedactedAt, responsePayload, responseRedactedAt, resultSummaryPayload, providerRequestId, providerErrorCode, retentionExpiresAt, createdAt, completedAt, now, versionNo, expiredReclaimAllowed && allowed);
    }

    public AiInvocation withAsyncJobId(Long nextAsyncJobId, Instant now) {
        return new AiInvocation(
                id, sourceAppId, tenantId, Objects.requireNonNull(nextAsyncJobId, "asyncJobId must not be null"),
                invocationType, useCaseCode, bizType, bizId, templateVersion, providerCode, modelName,
                idempotencyKey, status, attemptCount, leaseExpiresAt, nextAttemptAt, lastAttemptAt,
                requestPayload, requestRedactedAt, responsePayload, responseRedactedAt, resultSummaryPayload,
                providerRequestId, providerErrorCode, retentionExpiresAt, createdAt, completedAt,
                Objects.requireNonNull(now, "now must not be null"), versionNo, expiredReclaimAllowed);
    }

    public AiInvocation running(int nextAttemptCount, Instant nextLeaseExpiresAt, Instant now) {
        return new AiInvocation(
                id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId,
                templateVersion, providerCode, modelName, idempotencyKey, AiInvocationStatus.RUNNING,
                nextAttemptCount, Objects.requireNonNull(nextLeaseExpiresAt, "leaseExpiresAt must not be null"),
                null, Objects.requireNonNull(now, "now must not be null"), requestPayload, requestRedactedAt,
                responsePayload, responseRedactedAt, resultSummaryPayload, providerRequestId, null,
                retentionExpiresAt, createdAt, null, now, versionNo, expiredReclaimAllowed);
    }

    public AiInvocation completed(
            AiStoredPayload nextResponsePayload,
            Instant nextResponseRedactedAt,
            String nextResultSummaryPayload,
            String nextProviderRequestId,
            Instant nextRetentionExpiresAt,
            Instant now
    ) {
        return new AiInvocation(
                id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId,
                templateVersion, providerCode, modelName, idempotencyKey, AiInvocationStatus.SUCCEEDED,
                attemptCount, null, null, lastAttemptAt, requestPayload, requestRedactedAt,
                nextResponsePayload, nextResponseRedactedAt, nextResultSummaryPayload, nextProviderRequestId,
                null, nextRetentionExpiresAt, createdAt,
                Objects.requireNonNull(now, "now must not be null"), now, versionNo, expiredReclaimAllowed);
    }

    public AiInvocation retryableFailure(String nextProviderErrorCode, String nextResultSummaryPayload, Instant nextAttemptAt, Instant now) {
        return new AiInvocation(
                id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId,
                templateVersion, providerCode, modelName, idempotencyKey, AiInvocationStatus.PENDING,
                attemptCount, null, Objects.requireNonNull(nextAttemptAt, "nextAttemptAt must not be null"),
                lastAttemptAt, requestPayload, requestRedactedAt, responsePayload, responseRedactedAt,
                nextResultSummaryPayload, providerRequestId, requireText(nextProviderErrorCode, "providerErrorCode"),
                retentionExpiresAt, createdAt, null, Objects.requireNonNull(now, "now must not be null"), versionNo, expiredReclaimAllowed);
    }

    public AiInvocation failed(String nextProviderErrorCode, String nextResultSummaryPayload, Instant now) {
        return new AiInvocation(
                id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId,
                templateVersion, providerCode, modelName, idempotencyKey, AiInvocationStatus.FAILED,
                attemptCount, null, null, lastAttemptAt, requestPayload, requestRedactedAt,
                responsePayload, responseRedactedAt, nextResultSummaryPayload, providerRequestId,
                requireText(nextProviderErrorCode, "providerErrorCode"), retentionExpiresAt,
                createdAt, Objects.requireNonNull(now, "now must not be null"), now, versionNo, expiredReclaimAllowed);
    }

    public AiInvocation withResultSummary(String summary, Instant now) {
        return new AiInvocation(id, sourceAppId, tenantId, asyncJobId, invocationType, useCaseCode, bizType, bizId,
                templateVersion, providerCode, modelName, idempotencyKey, status, attemptCount, leaseExpiresAt,
                nextAttemptAt, lastAttemptAt, requestPayload, requestRedactedAt, responsePayload, responseRedactedAt,
                summary, providerRequestId, providerErrorCode, retentionExpiresAt, createdAt, completedAt, now, versionNo, expiredReclaimAllowed);
    }

    private static String requireText(String value, String fieldName) {
        String normalized = normalize(value);
        if (normalized == null) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return normalized;
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
