package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import org.springframework.dao.OptimisticLockingFailureException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

public final class AsyncJobProgressService {

    private static final Logger log = LoggerFactory.getLogger(AsyncJobProgressService.class);

    private final AsyncJobRepository repository;
    private final Clock clock;

    public AsyncJobProgressService(AsyncJobRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }



    public AsyncJob updateProgress(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            int progressPercent,
            String progressDescription
    ) {
        AsyncJob job = mutate(tenantId, sourceAppId, jobId, current ->
                current.updateProgress(progressPercent, progressDescription, clock.instant()));
        log.info(
                "asyncJobProgressUpdated tenantId={} sourceAppId={} jobId={} jobType={} progressPercent={} status={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.progressPercent(),
                job.status(),
                job.traceId()
        );
        return job;
    }

    public AsyncJob updateProgress(AsyncJob job, int progressPercent, String progressDescription) {
        Objects.requireNonNull(job, "job must not be null");
        long expectedVersion = job.versionNo();
        job.updateProgress(progressPercent, progressDescription, clock.instant());
        if (!repository.updateIfVersionMatches(job, expectedVersion)) {
            throw new OptimisticLockingFailureException("async job changed concurrently");
        }
        log.info(
                "asyncJobProgressUpdated tenantId={} sourceAppId={} jobId={} jobType={} progressPercent={} status={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.progressPercent(),
                job.status(),
                job.traceId()
        );
        return job;
    }

    /** Updates only the current live execution; a stale worker cannot overwrite a newer attempt. */
    public Optional<AsyncJob> updateRunningProgressIfAttemptMatches(
            Long tenantId, Long sourceAppId, Long jobId, int attempt,
            int progressPercent, String progressDescription
    ) {
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob current = repository.findById(tenantId, sourceAppId, jobId).orElse(null);
            if (current == null || current.status() != AsyncJobStatus.RUNNING
                    || current.attempts() != attempt || current.cancellationRequestedAt() != null
                    || current.timeoutAt() != null && !current.timeoutAt().isAfter(clock.instant())) {
                return Optional.empty();
            }
            long version = current.versionNo();
            current.updateProgress(progressPercent, progressDescription, clock.instant());
            if (repository.updateIfVersionMatches(current, version)) {
                return Optional.of(current);
            }
        }
        return Optional.empty();
    }


    public AsyncJob updateResultPayload(Long tenantId, Long sourceAppId, Long jobId, Map<String, Object> resultPayload) {
        AsyncJob job = mutate(tenantId, sourceAppId, jobId, current -> current.updateResultPayload(resultPayload, clock.instant()));
        log.info(
                "asyncJobResultPayloadUpdated tenantId={} sourceAppId={} jobId={} jobType={} status={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.status(),
                job.traceId()
        );
        return job;
    }



    public AsyncJob updateStepResult(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload,
            String errorMessage
    ) {
        AsyncJob job = mutate(tenantId, sourceAppId, jobId, current ->
                current.updateStepResult(stepName, status, resultPayload, errorMessage, clock.instant()));
        log.info(
                "asyncJobStepResultUpdated tenantId={} sourceAppId={} jobId={} jobType={} stepName={} stepStatus={} jobStatus={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                stepName,
                status,
                job.status(),
                job.traceId()
        );
        return job;
    }

    public Optional<AsyncJob> updateRunningStepResultIfVersionMatches(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            long expectedVersionNo,
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload,
            String errorMessage
    ) {
        Long requiredTenantId = requireTenantId(tenantId);
        Long requiredSourceAppId = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Long requiredJobId = Objects.requireNonNull(jobId, "jobId must not be null");
        AsyncJob current = repository.findById(requiredTenantId, requiredSourceAppId, requiredJobId)
                .orElse(null);
        if (current == null
                || current.versionNo() != expectedVersionNo
                || current.status() != AsyncJobStatus.RUNNING
                || current.timeoutAt() != null && !current.timeoutAt().isAfter(clock.instant())) {
            return Optional.empty();
        }
        current.updateStepResult(stepName, status, resultPayload, errorMessage, clock.instant());
        if (!repository.updateIfVersionMatches(current, expectedVersionNo)) {
            return Optional.empty();
        }
        log.info(
                "asyncJobStepResultCasUpdated tenantId={} sourceAppId={} jobId={} jobType={} stepName={} "
                        + "stepStatus={} jobStatus={} traceId={}",
                current.tenantId(), current.sourceAppId(), current.jobId(), current.jobType(), stepName,
                status, current.status(), current.traceId()
        );
        return Optional.of(current);
    }

    public AsyncJob updateStepResult(
            AsyncJob job,
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload,
            String errorMessage
    ) {
        Objects.requireNonNull(job, "job must not be null");
        long expectedVersion = job.versionNo();
        job.updateStepResult(stepName, status, resultPayload, errorMessage, clock.instant());
        if (!repository.updateIfVersionMatches(job, expectedVersion)) {
            throw new OptimisticLockingFailureException("async job changed concurrently");
        }
        log.info(
                "asyncJobStepResultUpdated tenantId={} sourceAppId={} jobId={} jobType={} stepName={} stepStatus={} jobStatus={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                stepName,
                status,
                job.status(),
                job.traceId()
        );
        return job;
    }

    public AsyncJob updatePlatformStepResult(Long jobId, String stepName, AsyncJobStepStatus status,
            Map<String, Object> resultPayload, String errorMessage) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob current = repository.findPlatformById(jobId)
                    .orElseThrow(() -> new AsyncJobNotFoundException(jobId));
            long expectedVersionNo = current.versionNo();
            current.updateStepResult(stepName, status, resultPayload, errorMessage, clock.instant());
            if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                return current;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }


    private AsyncJob mutate(Long tenantId, Long sourceAppId, Long jobId, Consumer<AsyncJob> change) {
        Long requiredTenantId = requireTenantId(tenantId);
        Long requiredSourceAppId = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Long requiredJobId = Objects.requireNonNull(jobId, "jobId must not be null");
        for (int retry = 0; retry < 3; retry++) {
            AsyncJob current = requireJob(requiredTenantId, requiredSourceAppId, requiredJobId);
            long expectedVersionNo = current.versionNo();
            change.accept(current);
            if (repository.updateIfVersionMatches(current, expectedVersionNo)) {
                return current;
            }
        }
        throw new OptimisticLockingFailureException("async job changed concurrently");
    }


    private AsyncJob requireJob(Long tenantId, Long sourceAppId, Long jobId) {
        return repository.findById(tenantId, sourceAppId, jobId)
                .orElseThrow(() -> new AsyncJobNotFoundException(jobId));
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }
}
