package io.saasforge.asynctask.adapter.memory;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRunnableCursor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;

public final class InMemoryAsyncJobRepository implements AsyncJobRepository {

    private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();
        public synchronized void save(AsyncJob job) {
        jobs.put(job.jobId(), copy(job));
    }

    @Override
    public synchronized void insert(AsyncJob job) {
        if (jobs.containsKey(job.jobId()) || hasIdempotencyConflict(job)) {
            throw new IllegalStateException("async job already exists");
        }
        jobs.put(job.jobId(), copy(job));
    }

    @Override
    public synchronized boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
        AsyncJob current = jobs.get(job.jobId());
        if (current == null
                || !current.tenantId().equals(job.tenantId())
                || current.versionNo() != expectedVersionNo) {
            return false;
        }
        jobs.put(job.jobId(), copy(job));
        return true;
    }

    @Override
    public synchronized Optional<AsyncJob> findById(Long jobId) {
        return Optional.ofNullable(jobs.get(jobId)).map(InMemoryAsyncJobRepository::copy);
    }

    @Override
    public synchronized Optional<AsyncJob> findById(Long tenantId, Long jobId) {
        return Optional.ofNullable(jobs.get(jobId))
                .filter(job -> job.tenantId().equals(tenantId))
                .map(InMemoryAsyncJobRepository::copy);
    }

    @Override
    public synchronized Optional<AsyncJob> findById(Long tenantId, Long sourceAppId, Long jobId) {
        return AsyncJobRepository.super.findById(tenantId, sourceAppId, jobId);
    }

    @Override
    public synchronized Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
        return findById(tenantId, sourceAppId, jobId);
    }

    @Override
    public synchronized Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
        return findById(tenantId, jobId);
    }

    @Override
    public synchronized Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
        java.util.Objects.requireNonNull(executionScope).validate(tenantId, sourceAppId);
        if (idempotencyKey == null || idempotencyKey.isBlank()) { throw new IllegalArgumentException("idempotencyKey must not be blank"); }
        return jobs.values().stream()
                .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> job.tenantId().equals(tenantId))
                .filter(job -> idempotencyKey.equals(job.idempotencyKey()))
                .map(InMemoryAsyncJobRepository::copy)
                .findFirst();
    }

    @Override
    public synchronized Optional<AsyncJob> findNextRunnable(Instant now) {
        return jobs.values().stream()
                .filter(job -> job.runnableAt(now))
                .map(InMemoryAsyncJobRepository::copy)
                .findFirst();
    }

    @Override
    public synchronized Optional<AsyncJob> findNextRunnable(Long tenantId, Instant now) {
        return jobs.values().stream()
                .filter(job -> job.tenantId().equals(tenantId))
                .filter(job -> job.runnableAt(now))
                .map(InMemoryAsyncJobRepository::copy)
                .findFirst();
    }

    @Override
    public synchronized List<AsyncJob> findRunnable(Instant now, int limit) {
        return jobs.values().stream()
                .filter(job -> job.runnableAt(now))
                .sorted(runnableOrder())
                .limit(limit)
                .map(InMemoryAsyncJobRepository::copy)
                .toList();
    }

    @Override
    public synchronized List<AsyncJob> findRunnableAfter(
            Instant now,
            AsyncJobRunnableCursor cursor,
            int limit
    ) {
        return jobs.values().stream()
                .filter(job -> job.runnableAt(now))
                .filter(job -> cursor == null || cursor.precedes(job))
                .sorted(runnableOrder())
                .limit(limit)
                .map(InMemoryAsyncJobRepository::copy)
                .toList();
    }

    @Override
    public synchronized List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
        return jobs.values().stream()
                .filter(job -> job.tenantId().equals(tenantId))
                .filter(job -> job.runnableAt(now))
                .sorted(runnableOrder())
                .limit(limit)
                .map(InMemoryAsyncJobRepository::copy)
                .toList();
    }

    private static Comparator<AsyncJob> runnableOrder() {
        return Comparator.comparingInt(AsyncJob::priority).reversed()
                .thenComparing(AsyncJob::nextRunAt)
                .thenComparing(AsyncJob::createdAt)
                .thenComparing(AsyncJob::jobId);
    }

    @Override
    public synchronized List<AsyncJob> claimRunnable(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        List<AsyncJob> claimed = new java.util.ArrayList<>();
        for (AsyncJob candidate : jobs.values().stream()
                .filter(job -> job.runnableAt(now))
                .sorted(Comparator.comparing(AsyncJob::priority).reversed()
                        .thenComparing(AsyncJob::nextRunAt)
                        .thenComparing(AsyncJob::createdAt))
                .toList()) {
            if (claimed.size() >= limit) {
                break;
            }
            claimJob(candidate.jobId(), now).ifPresent(claimed::add);
        }
        return List.copyOf(claimed);
    }

    @Override
    public synchronized Optional<AsyncJob> claimById(Long jobId, Instant now) {
        AsyncJob current = jobs.get(jobId);
        if (current == null || !current.runnableAt(now)) {
            return Optional.empty();
        }
        return claimJob(jobId, now);
    }

    @Override
    public synchronized List<AsyncJob> claimWaitingTimedOut(
            AsyncJobStatus waitingStatus,
            String errorCode,
            Instant now,
            int limit
    ) {
        if (limit < 1) {
            return List.of();
        }
        List<AsyncJob> claimed = new java.util.ArrayList<>();
        for (AsyncJob candidate : findWaitingTimedOut(now, limit, waitingStatus)) {
            AsyncJob current = jobs.get(candidate.jobId());
            if (current == null
                    || current.status() != waitingStatus
                    || current.timeoutAt() == null
                    || current.timeoutAt().isAfter(now)) {
                continue;
            }
            AsyncJob mutable = copy(current);
            mutable.markTimedOut(errorCode, now);
            jobs.put(mutable.jobId(), mutable);
            claimed.add(copy(mutable));
        }
        return List.copyOf(claimed);
    }

    @Override
    public synchronized List<AsyncJob> claimRunningTimedOut(Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        List<AsyncJob> claimed = new java.util.ArrayList<>();
        for (AsyncJob candidate : findRunningTimedOut(now, limit)) {
            AsyncJob current = jobs.get(candidate.jobId());
            if (current == null
                    || current.status() != AsyncJobStatus.RUNNING
                    || current.timeoutAt() == null
                    || current.timeoutAt().isAfter(now)) {
                continue;
            }
            AsyncJob mutable = copy(current);
            mutable.markRunningTimedOut("job execution timeout", now);
            jobs.put(mutable.jobId(), mutable);
            claimed.add(copy(mutable));
        }
        return List.copyOf(claimed);
    }

    @Override
    public synchronized List<AsyncJob> claimQueuedTimedOut(Instant now, int limit) {
        if (limit < 1) { return List.of(); }
        List<AsyncJob> expired = jobs.values().stream()
                .filter(job -> job.status() == AsyncJobStatus.PENDING || job.status() == AsyncJobStatus.WAITING_RETRY)
                .filter(job -> job.timeoutAt() != null && !job.timeoutAt().isAfter(now))
                .sorted(java.util.Comparator.comparing(AsyncJob::timeoutAt).thenComparing(AsyncJob::jobId))
                .limit(limit).map(InMemoryAsyncJobRepository::copy).toList();
        for (AsyncJob job : expired) {
            job.markQueuedTimedOut("job expired before execution", now);
            jobs.put(job.jobId(), copy(job));
        }
        return expired;
    }

    private Optional<AsyncJob> claimJob(Long jobId, Instant now) {
        AsyncJob current = jobs.get(jobId);
        if (current == null || !current.runnableAt(now)) {
            return Optional.empty();
        }
        AsyncJob mutable = copy(current);
        mutable.markRunning(now);
        jobs.put(mutable.jobId(), mutable);
        return Optional.of(copy(mutable));
    }

    @Override
    public synchronized AsyncJobPage page(AsyncJobPageQuery query) {
        return pageMatching(query, null);
    }

    @Override
    public synchronized AsyncJobPage pageByJobTypes(AsyncJobPageQuery query, Set<String> jobTypes) {
        return pageMatching(query, Set.copyOf(jobTypes));
    }

    private AsyncJobPage pageMatching(AsyncJobPageQuery query, Set<String> jobTypes) {
        List<AsyncJob> matching = jobs.values().stream()
                .filter(job -> job.tenantId().equals(query.tenantId()))
                .filter(job -> query.sourceAppId() == null || Objects.equals(job.sourceAppId(), query.sourceAppId()))
                .filter(job -> !query.excludedJobTypes().contains(job.jobType()))
                .filter(job -> jobTypes == null || jobTypes.contains(job.jobType()))
                .filter(job -> !hasText(query.jobType()) || job.jobType().equals(query.jobType()))
                .filter(job -> !hasText(query.bizType()) || job.bizType().equals(query.bizType()))
                .filter(job -> !hasText(query.bizId()) || job.bizId().equals(query.bizId()))
                .filter(job -> query.status() == null || job.status() == query.status())
                .filter(job -> query.requestedByType() == null
                        || job.requestedBy().actorType() == query.requestedByType())
                .filter(job -> query.requestedById() == null
                        || Objects.equals(job.requestedBy().actorId(), query.requestedById()))
                .filter(job -> query.createdFrom() == null || !job.createdAt().isBefore(query.createdFrom()))
                .filter(job -> query.createdTo() == null || !job.createdAt().isAfter(query.createdTo()))
                .sorted(Comparator.comparing(AsyncJob::createdAt).reversed()
                        .thenComparing(AsyncJob::jobId, Comparator.reverseOrder()))
                .toList();
        long offset = (long) (query.pageNo() - 1) * query.pageSize();
        List<AsyncJob> items = matching.stream()
                .skip(offset)
                .limit(query.pageSize())
                .map(InMemoryAsyncJobRepository::copy)
                .toList();
        return new AsyncJobPage(items, matching.size(), query.pageNo(), query.pageSize());
    }

    @Override
    public synchronized List<AsyncJob> findRunningTimedOut(Instant now, int limit) {
        return jobs.values().stream()
                .filter(job -> job.status() == AsyncJobStatus.RUNNING)
                .filter(job -> job.timeoutAt() != null && !job.timeoutAt().isAfter(now))
                .sorted(Comparator.comparing(AsyncJob::timeoutAt).thenComparing(AsyncJob::jobId))
                .limit(limit)
                .map(InMemoryAsyncJobRepository::copy)
                .toList();
    }

    @Override
    public synchronized boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
        AsyncJob current = jobs.get(jobId);
        if (current == null
                || !current.tenantId().equals(tenantId)
                || current.executionScope() != io.saasforge.security.ExecutionScope.APP
                || !java.util.Objects.equals(current.sourceAppId(), sourceAppId)
                || current.versionNo() != expectedVersionNo) {
            return false;
        }
        jobs.remove(jobId);
        return true;
    }

    @Override
    public synchronized boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
        AsyncJob current = jobs.get(jobId);
        if (current == null || current.executionScope() != io.saasforge.security.ExecutionScope.PLATFORM
                || current.versionNo() != expectedVersionNo) return false;
        jobs.remove(jobId);
        return true;
    }

    @Override
    public synchronized List<AsyncJob> findWaitingInputTimedOut(Instant now, int limit) {
        return findWaitingTimedOut(now, limit, AsyncJobStatus.WAITING_INPUT);
    }

    @Override
    public synchronized List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
        return findWaitingTimedOut(now, limit, AsyncJobStatus.WAITING_CALLBACK);
    }

    private List<AsyncJob> findWaitingTimedOut(Instant now, int limit, AsyncJobStatus status) {
        if (limit < 1) {
            return List.of();
        }
        return jobs.values().stream()
                .filter(job -> job.status() == status)
                .filter(job -> job.timeoutAt() != null)
                .filter(job -> !job.timeoutAt().isAfter(now))
                .sorted(Comparator.comparing(AsyncJob::timeoutAt))
                .limit(limit)
                .map(InMemoryAsyncJobRepository::copy)
                .toList();
    }

    private static AsyncJob copy(AsyncJob job) {
        return AsyncJob.rehydrate(
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.requestedBy(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.payload(),
                job.maxAttempts(),
                job.idempotencyKey(),
                job.triggerMode(),
                job.priority(),
                job.timeoutAt(),
                job.traceId(),
                job.createdAt(),
                job.steps(),
                job.status(),
                job.attempts(),
                job.progressPercent(),
                job.progressDescription(),
                job.resultPayload(),
                job.lastError(),
                job.nextRunAt(),
                job.startedAt(),
                job.finishedAt(),
                job.updatedAt(),
                job.versionNo(),
                job.cancellationRequestedAt(),
                job.retryOnTimeout(),
                job.retryBaselineAttempt(),
                job.queuedTimeoutCount(),
                job.executionScope()
        );
    }

    private boolean hasIdempotencyConflict(AsyncJob candidate) {
        if (candidate.idempotencyKey() == null || candidate.idempotencyKey().isBlank()) {
            return false;
        }
        return jobs.values().stream()
                .anyMatch(job -> job.executionScope() == candidate.executionScope()
                        && java.util.Objects.equals(job.sourceAppId(), candidate.sourceAppId())
                        && job.tenantId().equals(candidate.tenantId())
                        && candidate.idempotencyKey().equals(job.idempotencyKey()));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(Long tenantId, Long sourceAppId, String jobType, String bizType, String bizId) {
            throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(Long tenantId, String jobType, String bizType, java.util.Collection<String> bizIds) {
            throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }
}
