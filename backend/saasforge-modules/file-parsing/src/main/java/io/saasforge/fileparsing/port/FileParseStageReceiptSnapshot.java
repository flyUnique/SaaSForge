package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseStageReceiptSnapshot(
        Long receiptId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long asyncJobId,
        FileParseStageCode stageCode,
        int stageOrder,
        String processorCode,
        String processorVersion,
        int stageAttempt,
        int jobAttempt,
        String stageIdempotencyKey,
        FileParseExecutionTarget executionTarget,
        String invocationCode,
        FileParseStageReceiptStatus status,
        String inputDigest,
        String outputDigest,
        Map<String, Object> inputArtifactRefs,
        Map<String, Object> outputArtifactRefs,
        Map<String, Object> safeMetrics,
        String errorCode,
        boolean retryable,
        Instant callbackDeadline,
        Instant createdAt,
        Instant dispatchedAt,
        Instant completedAt,
        long versionNo,
        long requestGeneration,
        String outputPayload,
        String outputPayloadDigest,
        String outputSchemaVersion,
        Map<String, Object> outputSafeContext,
        Instant outputRedactedAt
) {



    public FileParseStageReceiptSnapshot {
        receiptId = requireId(receiptId, "receiptId");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        asyncJobId = requireId(asyncJobId, "asyncJobId");
        stageCode = Objects.requireNonNull(stageCode, "stageCode must not be null");
        if (stageOrder < 1) {
            throw new IllegalArgumentException("stageOrder must be positive");
        }
        processorCode = requireText(processorCode, "processorCode");
        processorVersion = requireText(processorVersion, "processorVersion");
        if (stageAttempt < 1) {
            throw new IllegalArgumentException("stageAttempt must be positive");
        }
        if (jobAttempt < 1) {
            throw new IllegalArgumentException("jobAttempt must be positive");
        }
        stageIdempotencyKey = requireText(stageIdempotencyKey, "stageIdempotencyKey");
        executionTarget = Objects.requireNonNull(executionTarget, "executionTarget must not be null");
        status = Objects.requireNonNull(status, "status must not be null");
        inputDigest = requireText(inputDigest, "inputDigest");
        inputArtifactRefs = inputArtifactRefs == null ? Map.of() : Map.copyOf(inputArtifactRefs);
        outputArtifactRefs = outputArtifactRefs == null ? Map.of() : Map.copyOf(outputArtifactRefs);
        safeMetrics = safeMetrics == null ? Map.of() : Map.copyOf(safeMetrics);
        outputSafeContext = outputSafeContext == null ? Map.of() : Map.copyOf(outputSafeContext);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (requestGeneration < 0) {
            throw new IllegalArgumentException("requestGeneration must not be negative");
        }
        if (outputRedactedAt != null) {
            if (outputPayload != null || isBlank(outputPayloadDigest) || isBlank(outputSchemaVersion)) {
                throw new IllegalArgumentException("redacted stage output must retain only digest and schema metadata");
            }
        } else {
            boolean hasOutput = outputPayload != null || outputPayloadDigest != null || outputSchemaVersion != null;
            if (hasOutput && (isBlank(outputPayload) || isBlank(outputPayloadDigest) || isBlank(outputSchemaVersion))) {
                throw new IllegalArgumentException("stage output fields must be complete");
            }
        }
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public FileParseStageOutput stageOutput() {
        if (outputPayload == null || outputRedactedAt != null) {
            return null;
        }
        return new FileParseStageOutput(
                outputPayload,
                outputPayloadDigest,
                outputSchemaVersion,
                outputSafeContext,
                requestGeneration,
                stageAttempt
        );
    }
}
