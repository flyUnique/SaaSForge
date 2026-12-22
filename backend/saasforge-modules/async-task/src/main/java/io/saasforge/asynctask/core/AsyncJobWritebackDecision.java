package io.saasforge.asynctask.core;

import java.util.Map;
import java.util.Objects;

public record AsyncJobWritebackDecision(
        AsyncJobResult jobResult,
        Map<String, Object> safeEvidence
) {

    public AsyncJobWritebackDecision {
        Objects.requireNonNull(jobResult, "jobResult must not be null");
        safeEvidence = Map.copyOf(Objects.requireNonNull(safeEvidence, "safeEvidence must not be null"));
    }

    public boolean continuesExecution() {
        return jobResult.outcome() == AsyncJobResultOutcome.CONTINUE;
    }
}
