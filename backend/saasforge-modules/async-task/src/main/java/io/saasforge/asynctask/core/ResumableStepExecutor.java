package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.security.ExecutionScope;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Executes opt-in durable steps that can resume after a process restart.
 *
 * <p>Every step must reconstruct all required inputs from the reloaded job, published configuration,
 * file bindings, or earlier persisted step results. Steps that depend on transient in-memory state must
 * use the non-resumable executor instead.</p>
 */
public final class ResumableStepExecutor {

    private final AsyncJobRepository repository;
    private final AsyncJobProgressService progress;

    public ResumableStepExecutor(AsyncJobRepository repository, AsyncJobProgressService progress) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.progress = Objects.requireNonNull(progress, "progress must not be null");
    }

    public AsyncJobResult execute(AsyncJob job, List<ResumableAsyncStep> steps) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(steps, "steps must not be null");
        Map<String, Object> mergedResult = new LinkedHashMap<>();
        for (ResumableAsyncStep step : steps) {
            Objects.requireNonNull(step, "step must not be null");
            AsyncJob latest = reload(job);
            AsyncJobStep existing = findStep(latest, step.stepName());
            if (existing != null && existing.status() == AsyncJobStepStatus.SUCCEEDED) {
                mergedResult.putAll(existing.resultPayload());
                continue;
            }

            AsyncStepResult result;
            try {
                result = Objects.requireNonNull(
                        step.action().apply(latest),
                        "step result must not be null"
                );
            } catch (Exception ex) {
                updateStepResult(
                        latest,
                        step.stepName(),
                        AsyncJobStepStatus.FAILED,
                        Map.of(),
                        ex.getMessage()
                );
                return AsyncJobResult.failure(ex.getMessage());
            }

            updateStepResult(
                    latest,
                    step.stepName(),
                    result.succeeded() ? AsyncJobStepStatus.SUCCEEDED : AsyncJobStepStatus.FAILED,
                    result.resultPayload(),
                    result.errorMessage()
            );
            if (result.succeeded()) {
                mergedResult.putAll(result.resultPayload());
                continue;
            }
            return result.retryable()
                    ? AsyncJobResult.failure(result.errorMessage())
                    : AsyncJobResult.permanentFailure(result.errorMessage());
        }
        return AsyncJobResult.success(mergedResult);
    }

    private AsyncJob reload(AsyncJob job) {
        return (job.executionScope() == ExecutionScope.PLATFORM
                ? repository.findPlatformById(job.jobId())
                : repository.findById(job.tenantId(), job.sourceAppId(), job.jobId()))
                .orElseThrow(() -> new AsyncJobNotFoundException(job.jobId()));
    }

    private void updateStepResult(AsyncJob job, String stepName, AsyncJobStepStatus status,
            Map<String, Object> resultPayload, String errorMessage) {
        if (job.executionScope() == ExecutionScope.PLATFORM) {
            progress.updatePlatformStepResult(job.jobId(), stepName, status, resultPayload, errorMessage);
        } else {
            progress.updateStepResult(job.tenantId(), job.sourceAppId(), job.jobId(), stepName,
                    status, resultPayload, errorMessage);
        }
    }

    private static AsyncJobStep findStep(AsyncJob job, String stepName) {
        return job.steps().stream()
                .filter(step -> step.stepName().equals(stepName))
                .findFirst()
                .orElse(null);
    }
}
