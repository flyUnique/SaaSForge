package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRunnableCursor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobSummary;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public interface AsyncJobRepository {

    void insert(AsyncJob job);

    /** Serializes one scoped idempotency key in the owning transaction. */
    default void lockSubmission(ExecutionScope scope,Long tenantId,Long sourceAppId,String idempotencyKey) {
        Objects.requireNonNull(scope).validate(tenantId,sourceAppId);Objects.requireNonNull(idempotencyKey);
    }


    /** Owning transaction serializes initial technical admissions and control actions. */
    default Optional<AsyncJob> lockById(ExecutionScope scope,Long tenantId,Long sourceAppId,Long jobId) {
        Objects.requireNonNull(scope).validate(tenantId,sourceAppId);
        return findById(jobId).filter(job -> job.executionScope()==scope && tenantId.equals(job.tenantId()) && Objects.equals(sourceAppId,job.sourceAppId()));
    }


    boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo);

    Optional<AsyncJob> findById(Long jobId);

    Optional<AsyncJob> findById(Long tenantId, Long jobId);

    default Optional<AsyncJob> findById(Long tenantId, Long sourceAppId, Long jobId) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return findById(tenantId, jobId)
                .filter(job -> job.executionScope() == ExecutionScope.APP && sourceAppId.equals(job.sourceAppId()));
    }

    /** Internal platform execution lookup, never an App-scoped authorization fallback. */
    default Optional<AsyncJob> findPlatformById(Long jobId) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        return findById(TenantIds.DEFAULT_PLATFORM_TENANT_ID, jobId)
                .filter(job -> job.executionScope() == ExecutionScope.PLATFORM && job.sourceAppId() == null);
    }

    default List<AsyncJob> findByIds(Long tenantId, Set<Long> jobIds) {
        return jobIds.stream()
                .map(jobId -> findById(tenantId, jobId))
                .flatMap(Optional::stream)
                .toList();
    }

    /** Returns the tenant-scoped aggregate while holding an exclusive row lock until transaction completion. */
    Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId);

    /** App authorization predicates must be applied before acquiring a row lock. */
    default Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
        throw new UnsupportedOperationException("App-scoped row locking must be implemented explicitly");
    }


    /** Exact App-scoped lock that fails closed when another transaction owns the Job. */
    default Optional<AsyncJob> tryFindByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
        return Optional.empty();
    }

    Optional<AsyncJob> findByIdempotencyKey(ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey);

    Optional<AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    );

    List<AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            Collection<String> bizIds
    );

    Optional<AsyncJob> findNextRunnable(Instant now);

    default Optional<AsyncJob> findNextRunnable(Long tenantId, Instant now) {
        return findRunnable(tenantId, now, 1).stream().findFirst();
    }

    List<AsyncJob> findRunnable(Instant now, int limit);

    List<AsyncJob> findRunnableAfter(Instant now, AsyncJobRunnableCursor cursor, int limit);

    List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit);

    /**
     * Claims runnable jobs for exclusive execution.
     * Moves rows from {@code PENDING}/{@code WAITING_RETRY} to {@code RUNNING} with
     * {@code FOR UPDATE SKIP LOCKED} semantics (or equivalent in-memory claim).
     */
    List<AsyncJob> claimRunnable(Instant now, int limit);

    /**
     * Claims one job by id when it is currently runnable.
     * Returns empty when missing, not runnable, or already claimed by another worker.
     */
    Optional<AsyncJob> claimById(Long jobId, Instant now);

    /**
     * Claims timed-out waiting jobs into {@code TIMEOUT}.
     */
    List<AsyncJob> claimWaitingTimedOut(AsyncJobStatus waitingStatus, String errorCode, Instant now, int limit);

    /**
     * Atomically resolves expired RUNNING jobs: opted-in jobs with budget requeue into WAITING_RETRY;
     * other jobs become TIMEOUT, and requested cancellations become CANCELLED.
     */
    List<AsyncJob> claimRunningTimedOut(Instant now, int limit);

    /**
     * Atomically resolves expired PENDING/WAITING_RETRY jobs without fabricating execution attempts.
     * Opted-in jobs consume a queued-timeout budget unit and requeue while budget remains.
     */
    List<AsyncJob> claimQueuedTimedOut(Instant now, int limit);

    AsyncJobPage page(AsyncJobPageQuery query);

    /** Current-App jobs plus explicitly platform-scoped jobs for the platform tenant only. */
    AsyncJobPage pageVisible(AsyncJobPageQuery query);

    default AsyncJobSummary.Page pageVisibleSummaries(AsyncJobPageQuery query) {
        return AsyncJobSummary.Page.from(pageVisible(query));
    }

    AsyncJobPage pageByJobTypes(AsyncJobPageQuery query, Set<String> jobTypes);

    List<AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            Set<String> jobTypes,
            Set<AsyncJobStatus> statuses,
            Instant cutoff,
            Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    );

    List<AsyncJob> findRunningTimedOut(Instant now, int limit);

    /** Atomically deletes a terminal job and its owned references only for the exact scope and version. */
    boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo);

    /** Uses the same owned-reference deletion protocol for an explicitly platform-scoped job. */
    boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo);

    /** Timed-out interactive jobs must be closed even though they are intentionally not runnable. */
    List<AsyncJob> findWaitingInputTimedOut(Instant now, int limit);

    List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit);
}
