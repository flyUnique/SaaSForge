package io.saasforge.asynctask.core;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record AsyncJobWaitingCallbackPrepared(
        String evidenceStepName,
        Map<String, Object> safeEvidence
) {

    public AsyncJobWaitingCallbackPrepared {
        evidenceStepName = Objects.requireNonNull(evidenceStepName, "evidenceStepName must not be null");
        safeEvidence = Map.copyOf(Objects.requireNonNull(safeEvidence, "safeEvidence must not be null"));
    }

    public static void mergeHandlerSteps(AsyncJob job, List<AsyncJobStep> handlerSteps, Instant now) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(handlerSteps, "handlerSteps must not be null");
        for (AsyncJobStep handlerStep : handlerSteps) {
            mergeStep(job, Objects.requireNonNull(handlerStep, "handler step must not be null"), now);
        }
    }

    public void mergeEvidence(AsyncJob job, Instant now) {
        mergeStep(
                Objects.requireNonNull(job, "job must not be null"),
                AsyncJobStep.succeeded(evidenceStepName, safeEvidence),
                now
        );
    }

    private static void mergeStep(AsyncJob job, AsyncJobStep step, Instant now) {
        AsyncJobStep existing = job.steps().stream()
                .filter(candidate -> candidate.stepName().equals(step.stepName()))
                .findFirst()
                .orElse(null);
        if (existing == null) {
            job.addStep(step);
            return;
        }
        if (!existing.equals(step)) {
            throw new IllegalStateException("async job step evidence conflicts for " + step.stepName());
        }
    }
}
