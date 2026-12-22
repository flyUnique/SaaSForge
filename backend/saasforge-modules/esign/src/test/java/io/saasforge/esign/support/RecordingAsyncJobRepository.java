package io.saasforge.esign.support;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;

import java.util.ArrayList;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public final class RecordingAsyncJobRepository implements AsyncJobRepository {
        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            throw new AssertionError("optimistic update is not expected in this fixture");
        }


    private final List<AsyncJob> submitted = new ArrayList<>();
    private final boolean failOnInsert;

    public RecordingAsyncJobRepository() {
        this(false);
    }

    public RecordingAsyncJobRepository(boolean failOnInsert) {
        this.failOnInsert = failOnInsert;
    }

    @Override
    public synchronized void insert(AsyncJob job) {
        if (failOnInsert) {
            throw new IllegalStateException("async job submission failed");
        }
        submitted.add(job);
    }

    @Override
    public Optional<AsyncJob> findById(Long jobId) {
        return submitted().stream().filter(job -> job.jobId().equals(jobId)).findFirst();
    }

    @Override
    public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
        return submitted().stream()
                .filter(job -> job.tenantId().equals(tenantId) && job.jobId().equals(jobId))
                .findFirst();
    }

    @Override
    public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
        return submitted().stream()
                .filter(job -> job.executionScope() == scope)
                    .filter(job -> java.util.Objects.equals(job.tenantId(), tenantId))
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                .filter(job -> idempotencyKey.equals(job.idempotencyKey()))
                .findFirst();
    }

    @Override
    public Optional<AsyncJob> findNextRunnable(Instant now) {
        return Optional.empty();
    }

    @Override
    public List<AsyncJob> findRunnable(Instant now, int limit) {
        return List.of();
    }

    @Override
    public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
        return List.of();
    }

    public synchronized List<AsyncJob> submitted() {
        return List.copyOf(submitted);
    }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findById(tenantId, jobId).filter(job -> sourceAppId.equals(job.sourceAppId()));
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new AssertionError("Unused async capability: page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
}
