package io.saasforge.asynctask.core;

import java.util.Map;

public record AsyncStepResult(boolean succeeded, boolean retryable, Map<String, Object> resultPayload, String errorMessage) {

    public AsyncStepResult {
        resultPayload = Map.copyOf(resultPayload);
    }

    public static AsyncStepResult success(Map<String, Object> resultPayload) {
        return new AsyncStepResult(true, false, resultPayload, null);
    }

    public static AsyncStepResult failure(String errorMessage) {
        return new AsyncStepResult(false, true, Map.of(), errorMessage);
    }

    public static AsyncStepResult permanentFailure(String errorMessage) {
        return new AsyncStepResult(false, false, Map.of(), errorMessage);
    }
}
