package io.saasforge.asynctask.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MultiStepExecutor {

    public AsyncJobResult execute(AsyncJob job, List<AsyncStep> steps) {
        Map<String, Object> mergedResult = new LinkedHashMap<>();
        for (AsyncStep step : steps) {
            try {
                AsyncStepResult result = step.execute(job);
                if (result.succeeded()) {
                    job.addStep(AsyncJobStep.succeeded(step.stepName(), result.resultPayload()));
                    mergedResult.putAll(result.resultPayload());
                    continue;
                }

                job.addStep(AsyncJobStep.failed(step.stepName(), result.errorMessage()));
                return result.retryable()
                        ? AsyncJobResult.failure(result.errorMessage())
                        : AsyncJobResult.permanentFailure(result.errorMessage());
            } catch (Exception ex) {
                job.addStep(AsyncJobStep.failed(step.stepName(), ex.getMessage()));
                return AsyncJobResult.failure(ex.getMessage());
            }
        }
        return AsyncJobResult.success(mergedResult);
    }
}
