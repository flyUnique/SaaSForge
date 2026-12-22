package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobCancellationProbe;
import io.saasforge.asynctask.port.AsyncJobRepository;

import java.util.Objects;

public final class RepositoryAsyncJobCancellationProbe implements AsyncJobCancellationProbe {

    private final AsyncJobRepository repository;

    public RepositoryAsyncJobCancellationProbe(AsyncJobRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    public boolean isCancellationRequested(Long tenantId, Long jobId, int attempt) {
        return repository.findById(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(jobId, "jobId must not be null")
                )
                .filter(job -> job.attempts() == attempt)
                .map(job -> job.cancellationRequestedAt() != null)
                .orElse(false);
    }
}
