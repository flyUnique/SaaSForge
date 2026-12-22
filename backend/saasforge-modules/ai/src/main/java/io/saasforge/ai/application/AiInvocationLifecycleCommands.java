package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.ai.core.AiInvocationType;

import java.time.Duration;
import java.util.Objects;

public final class AiInvocationLifecycleCommands {

    private AiInvocationLifecycleCommands() {
    }

    public record CreateOrClaim(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String useCaseCode,
            String bizType,
            String bizId,
            Integer templateVersion,
            String providerCode,
            String modelName,
            String idempotencyKey,
            JsonNode requestPayload,
            Duration leaseDuration,
            boolean allowExpiredReclaim
    ) {
        public CreateOrClaim(Long sourceAppId, Long tenantId, AiInvocationType invocationType, String useCaseCode,
                String bizType, String bizId, Integer templateVersion, String providerCode, String modelName,
                String idempotencyKey, JsonNode requestPayload, Duration leaseDuration) {
            this(sourceAppId, tenantId, invocationType, useCaseCode, bizType, bizId, templateVersion, providerCode,
                    modelName, idempotencyKey, requestPayload, leaseDuration, true);
        }
        public CreateOrClaim {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(invocationType, "invocationType must not be null");
            providerCode = requireText(providerCode, "providerCode");
            modelName = requireText(modelName, "modelName");
            idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
            Objects.requireNonNull(requestPayload, "requestPayload must not be null");
            requestPayload = requestPayload.deepCopy();
            Objects.requireNonNull(leaseDuration, "leaseDuration must not be null");
            if (leaseDuration.isZero() || leaseDuration.isNegative()) {
                throw new IllegalArgumentException("leaseDuration must be positive");
            }
        }
    }

    public record AttachAsyncJob(
            Long sourceAppId,
            Long tenantId,
            Long invocationId,
            Long asyncJobId
    ) {
        public AttachAsyncJob {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(invocationId, "invocationId must not be null");
            Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        }
    }

    public record ClaimAsyncAttempt(
            Long sourceAppId,
            Long tenantId,
            Long invocationId,
            Long asyncJobId,
            Duration leaseDuration
    ) {
        public ClaimAsyncAttempt {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(invocationId, "invocationId must not be null");
            Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
            Objects.requireNonNull(leaseDuration, "leaseDuration must not be null");
            if (leaseDuration.isZero() || leaseDuration.isNegative()) {
                throw new IllegalArgumentException("leaseDuration must be positive");
            }
        }
    }

    public record Complete(
            Long sourceAppId,
            Long tenantId,
            Long invocationId,
            int expectedAttemptNo,
            JsonNode responsePayload,
            String resultSummaryPayload,
            String providerRequestId
    ) {
        public Complete {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(invocationId, "invocationId must not be null");
            if (expectedAttemptNo < 1) {
                throw new IllegalArgumentException("expectedAttemptNo must be at least 1");
            }
            Objects.requireNonNull(responsePayload, "responsePayload must not be null");
            responsePayload = responsePayload.deepCopy();
            resultSummaryPayload = resultSummaryPayload == null || resultSummaryPayload.isBlank()
                    ? "{}"
                    : resultSummaryPayload;
        }
    }

    public record Fail(
            Long sourceAppId,
            Long tenantId,
            Long invocationId,
            int expectedAttemptNo,
            String safeErrorCode,
            String resultSummaryPayload,
            Duration retryDelay
    ) {
        public Fail {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(invocationId, "invocationId must not be null");
            if (expectedAttemptNo < 1) {
                throw new IllegalArgumentException("expectedAttemptNo must be at least 1");
            }
            safeErrorCode = requireText(safeErrorCode, "safeErrorCode");
            resultSummaryPayload = resultSummaryPayload == null || resultSummaryPayload.isBlank()
                    ? "{}"
                    : resultSummaryPayload;
            retryDelay = retryDelay == null ? Duration.ofSeconds(30) : retryDelay;
            if (retryDelay.isNegative()) {
                throw new IllegalArgumentException("retryDelay must not be negative");
            }
        }
    }

    public record AsyncTerminalFailure(
            Long sourceAppId,
            Long tenantId,
            Long invocationId,
            Long asyncJobId,
            String safeErrorCode,
            String resultSummaryPayload
    ) {
        public AsyncTerminalFailure {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(invocationId, "invocationId must not be null");
            Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
            safeErrorCode = requireText(safeErrorCode, "safeErrorCode");
            resultSummaryPayload = resultSummaryPayload == null || resultSummaryPayload.isBlank()
                    ? "{}"
                    : resultSummaryPayload;
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
