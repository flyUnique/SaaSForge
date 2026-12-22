package io.saasforge.asynctask.core;

import java.util.Map;
import java.util.Objects;

public record AsyncJobStep(
        String stepName,
        AsyncJobStepStatus status,
        Map<String, Object> resultPayload,
        String errorMessage
) {

    public AsyncJobStep {
        if (stepName == null || stepName.isBlank()) {
            throw new IllegalArgumentException("stepName must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
    }

    public static AsyncJobStep succeeded(String stepName, Map<String, Object> resultPayload) {
        return new AsyncJobStep(stepName, AsyncJobStepStatus.SUCCEEDED, resultPayload, null);
    }

    public static AsyncJobStep failed(String stepName, String errorMessage) {
        return new AsyncJobStep(stepName, AsyncJobStepStatus.FAILED, Map.of(), errorMessage);
    }
}
