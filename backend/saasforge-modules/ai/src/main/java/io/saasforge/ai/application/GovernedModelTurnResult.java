package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.ai.port.AiStopReason;
import io.saasforge.ai.port.AiStreamAccounting;
import io.saasforge.ai.port.AiToolIntent;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record GovernedModelTurnResult(
        Status status,
        Long invocationId,
        JsonNode finalOutput,
        AiToolIntent toolIntent,
        String safeErrorCode,
        boolean retryable,
        String providerRequestId,
        int promptTokens,
        int completionTokens,
        AiStopReason stopReason,
        boolean idempotent,
        List<AiOutputValidationIssue> validationIssues,
        AiStreamAccounting streamAccounting,
        Instant retryAt
) {

    public GovernedModelTurnResult(Status status, Long invocationId, JsonNode finalOutput,
            AiToolIntent toolIntent, String safeErrorCode, boolean retryable, String providerRequestId,
            int promptTokens, int completionTokens, AiStopReason stopReason, boolean idempotent) {
        this(status, invocationId, finalOutput, toolIntent, safeErrorCode, retryable, providerRequestId,
                promptTokens, completionTokens, stopReason, idempotent, List.of(), null, null);
    }

    public GovernedModelTurnResult withStreamAccounting(AiStreamAccounting accounting) {
        return new GovernedModelTurnResult(status, invocationId, finalOutput, toolIntent, safeErrorCode, retryable,
                providerRequestId, accounting.usage().known() ? accounting.usage().promptTokens() : 0,
                accounting.usage().known() ? accounting.usage().completionTokens() : 0, stopReason, idempotent,
                validationIssues, accounting, retryAt);
    }

    public enum Status {
        FINAL,
        TOOL_INTENT,
        REDACTED,
        IN_PROGRESS,
        FAILED
    }

    public GovernedModelTurnResult {
        validationIssues = validationIssues == null ? List.of() : List.copyOf(validationIssues);
        status = Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(invocationId, "invocationId must not be null");
        finalOutput = finalOutput == null ? null : finalOutput.deepCopy();
        safeErrorCode = normalize(safeErrorCode);
        providerRequestId = normalize(providerRequestId);
        if (promptTokens < 0 || completionTokens < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
        stopReason = stopReason == null ? AiStopReason.COMPLETED : stopReason;
        if (retryAt != null && !retryable) {
            throw new IllegalArgumentException("retryAt requires a retryable result");
        }
        switch (status) {
            case FINAL -> {
                Objects.requireNonNull(finalOutput, "finalOutput must not be null for FINAL");
                if (toolIntent != null || safeErrorCode != null) {
                    throw new IllegalArgumentException("FINAL result must not contain toolIntent or safeErrorCode");
                }
            }
            case TOOL_INTENT -> {
                Objects.requireNonNull(toolIntent, "toolIntent must not be null for TOOL_INTENT");
                if (finalOutput != null || safeErrorCode != null) {
                    throw new IllegalArgumentException("TOOL_INTENT result must not contain finalOutput or safeErrorCode");
                }
            }
            case REDACTED, IN_PROGRESS, FAILED -> {
                if (safeErrorCode == null) {
                    throw new IllegalArgumentException("safeErrorCode must not be blank for non-terminal output results");
                }
                if (finalOutput != null || toolIntent != null) {
                    throw new IllegalArgumentException("failure-like result must not contain finalOutput or toolIntent");
                }
            }
        }
    }

    public static GovernedModelTurnResult finalOutput(
            Long invocationId,
            JsonNode finalOutput,
            String providerRequestId,
            int promptTokens,
            int completionTokens,
            AiStopReason stopReason,
            boolean idempotent
    ) {
        return new GovernedModelTurnResult(
                Status.FINAL,
                invocationId,
                finalOutput,
                null,
                null,
                false,
                providerRequestId,
                promptTokens,
                completionTokens,
                stopReason,
                idempotent
        );
    }

    public static GovernedModelTurnResult toolIntent(
            Long invocationId,
            AiToolIntent toolIntent,
            String providerRequestId,
            int promptTokens,
            int completionTokens,
            AiStopReason stopReason,
            boolean idempotent
    ) {
        return new GovernedModelTurnResult(
                Status.TOOL_INTENT,
                invocationId,
                null,
                toolIntent,
                null,
                false,
                providerRequestId,
                promptTokens,
                completionTokens,
                stopReason,
                idempotent
        );
    }

    public static GovernedModelTurnResult redacted(Long invocationId) {
        return new GovernedModelTurnResult(
                Status.REDACTED,
                invocationId,
                null,
                null,
                "AI_RESULT_REDACTED",
                false,
                null,
                0,
                0,
                AiStopReason.COMPLETED,
                true,
                List.of(),
                null,
                null
        );
    }

    public static GovernedModelTurnResult inProgress(Long invocationId, Instant retryAt) {
        return new GovernedModelTurnResult(
                Status.IN_PROGRESS,
                invocationId,
                null,
                null,
                "AI_MODEL_TURN_IN_PROGRESS",
                true,
                null,
                0,
                0,
                AiStopReason.COMPLETED,
                true,
                List.of(),
                null,
                Objects.requireNonNull(retryAt, "retryAt must not be null")
        );
    }

    public static GovernedModelTurnResult failed(Long invocationId, String safeErrorCode, boolean retryable, boolean idempotent) {
        return new GovernedModelTurnResult(
                Status.FAILED,
                invocationId,
                null,
                null,
                safeErrorCode,
                retryable,
                null,
                0,
                0,
                AiStopReason.COMPLETED,
                idempotent,
                List.of(),
                null,
                null
        );
    }

    public static GovernedModelTurnResult failed(Long invocationId, String safeErrorCode, boolean retryable,
            boolean idempotent, Instant retryAt) {
        return new GovernedModelTurnResult(Status.FAILED, invocationId, null, null, safeErrorCode, retryable,
                null, 0, 0, AiStopReason.COMPLETED, idempotent, List.of(), null, retryAt);
    }

    public static GovernedModelTurnResult failed(Long invocationId, String safeErrorCode, boolean retryable,
            boolean idempotent, List<AiOutputValidationIssue> validationIssues) {
        return new GovernedModelTurnResult(Status.FAILED, invocationId, null, null, safeErrorCode, retryable,
                null, 0, 0, AiStopReason.COMPLETED, idempotent, validationIssues, null, null);
    }

    public static GovernedModelTurnResult failed(Long invocationId, String safeErrorCode, boolean retryable,
            boolean idempotent, List<AiOutputValidationIssue> validationIssues, Instant retryAt) {
        return new GovernedModelTurnResult(Status.FAILED, invocationId, null, null, safeErrorCode, retryable,
                null, 0, 0, AiStopReason.COMPLETED, idempotent, validationIssues, null, retryAt);
    }

    @Override
    public JsonNode finalOutput() {
        return finalOutput == null ? null : finalOutput.deepCopy();
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
