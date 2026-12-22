package io.saasforge.asynctask.core;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record AsyncJobResult(
        AsyncJobResultOutcome outcome,
        boolean retryable,
        Map<String, Object> resultPayload,
        String errorMessage,
        AsyncJobWaitingCallbackPreparation preparation,
        Instant nextRunAt,
        boolean preserveRetryBudget
) {

    public AsyncJobResult(AsyncJobResultOutcome outcome, boolean retryable, Map<String, Object> resultPayload,
            String errorMessage, AsyncJobWaitingCallbackPreparation preparation, Instant nextRunAt) {
        this(outcome, retryable, resultPayload, errorMessage, preparation, nextRunAt, false);
    }

    /** Yielding work does not erase prior failures or move the existing execution deadline. */
    public static AsyncJobResult rescheduleAtPreservingRetryBudget(Instant nextRunAt,
            Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.RESCHEDULE, false, resultPayload, null, null, nextRunAt, true);
    }

    public AsyncJobResult {
        outcome = Objects.requireNonNull(outcome, "outcome must not be null");
        if (preserveRetryBudget && outcome != AsyncJobResultOutcome.RESCHEDULE) {
            throw new IllegalArgumentException("retry budget preservation requires a reschedule result");
        }
        if (outcome == AsyncJobResultOutcome.CANCELLED && retryable) {
            throw new IllegalArgumentException("cancelled async job result must not be retryable");
        }
        if (outcome == AsyncJobResultOutcome.RESCHEDULE) {
            Objects.requireNonNull(nextRunAt, "reschedule nextRunAt must not be null");
            if (retryable || preparation != null) {
                throw new IllegalArgumentException("reschedule is not a failure or callback preparation");
            }
        } else if (nextRunAt != null && (outcome != AsyncJobResultOutcome.FAILED || !retryable)) {
            throw new IllegalArgumentException("nextRunAt is only valid for reschedule or retryable failure results");
        }
        resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
    }

    public static AsyncJobResult rescheduleAt(Instant nextRunAt, Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.RESCHEDULE,
                false,
                resultPayload,
                null,
                null,
                nextRunAt);
    }

    public boolean succeeded() {
        return outcome == AsyncJobResultOutcome.SUCCEEDED;
    }

    public boolean waitingForInput() {
        return outcome == AsyncJobResultOutcome.WAITING_INPUT;
    }

    public static AsyncJobResult success(Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.SUCCEEDED,
                false,
                resultPayload,
                null,
                null,
                null);
    }

    public static AsyncJobResult failure(String errorMessage) {
        return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                true,
                Map.of(),
                errorMessage,
                null,
                null);
    }

    public static AsyncJobResult failureNotBefore(String errorMessage, Instant nextRunAt) {
        return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                true,
                Map.of(),
                errorMessage,
                null,
                Objects.requireNonNull(nextRunAt, "nextRunAt must not be null"));
    }

    public static AsyncJobResult permanentFailure(String errorMessage) {
        return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                false,
                Map.of(),
                errorMessage,
                null,
                null);
    }

    public static AsyncJobResult permanentFailure(String errorMessage, Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                false,
                resultPayload,
                errorMessage,
                null,
                null);
    }

    public static AsyncJobResult waitingForInput(String description, Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.WAITING_INPUT,
                false,
                resultPayload,
                Objects.requireNonNull(description, "description must not be null"),
                null,
                null);
    }

    public static AsyncJobResult waitingForCallback(String description, Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.WAITING_CALLBACK,
                false,
                resultPayload,
                Objects.requireNonNull(description, "description must not be null"),
                null,
                null);
    }

    public static AsyncJobResult waitingForPreparedCallback(
            String description,
            Map<String, Object> resultPayload,
            AsyncJobWaitingCallbackPreparation preparation
    ) {
        return new AsyncJobResult(AsyncJobResultOutcome.WAITING_CALLBACK,
                false,
                resultPayload,
                Objects.requireNonNull(description, "description must not be null"),
                Objects.requireNonNull(preparation, "preparation must not be null"),
                null);
    }

    public static AsyncJobResult continueExecution(Map<String, Object> resultPayload) {
        return new AsyncJobResult(AsyncJobResultOutcome.CONTINUE,
                false,
                resultPayload,
                null,
                null,
                null);
    }

    public static AsyncJobResult cancelled(String description) {
        return new AsyncJobResult(AsyncJobResultOutcome.CANCELLED,
                false,
                Map.of(),
                Objects.requireNonNull(description, "description must not be null"),
                null,
                null);
    }
}
