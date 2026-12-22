package io.saasforge.asynctask.core;

import java.util.Objects;
import java.util.function.Function;

public record ResumableAsyncStep(String stepName, Function<AsyncJob, AsyncStepResult> action) {

    public ResumableAsyncStep {
        if (stepName == null || stepName.isBlank()) {
            throw new IllegalArgumentException("stepName must not be blank");
        }
        Objects.requireNonNull(action, "action must not be null");
    }
}
