package io.saasforge.asynctask.core;

import java.util.function.Function;

public record AsyncStep(String stepName, Function<AsyncJob, AsyncStepResult> handler) {

    public AsyncStepResult execute(AsyncJob job) {
        return handler.apply(job);
    }
}
