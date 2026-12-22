package io.saasforge.dataexchange.application.importing;

import io.saasforge.dataexchange.support.AsyncJobSnapshots;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ImportProgressTrackerTest {

    private static final Long TENANT_ID = 101L;
    private static final Long SOURCE_APP_ID = 2L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void progressIsMonotonicAndNeverWritesPerRow() {
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        jobs.insert(job());
        MutableClock clock = new MutableClock(NOW);
        ImportProgressTracker tracker = new ImportProgressTracker(
                new AsyncJobProgressService(jobs, clock),
                clock,
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID
        );

        tracker.onRowsProcessed(ImportProgressTracker.Phase.VALIDATION, 1_000, 10_000);
        tracker.onRowsProcessed(ImportProgressTracker.Phase.VALIDATION, 1_001, 10_000);
        tracker.onRowsProcessed(ImportProgressTracker.Phase.APPLY, 2_000, 10_000);

        assertThat(jobs.progressValues()).hasSize(2);
        assertThat(jobs.progressValues()).isSorted();
        assertThat(jobs.progressValues()).doesNotContain(100);
    }

    @Test
    void elapsedOneSecondAllowsSamePercentDescriptionRefresh() {
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        jobs.insert(job());
        MutableClock clock = new MutableClock(NOW);
        ImportProgressTracker tracker = new ImportProgressTracker(
                new AsyncJobProgressService(jobs, clock),
                clock,
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID
        );

        tracker.onRowsProcessed(ImportProgressTracker.Phase.VALIDATION, 1_000, 10_000);
        clock.advance(Duration.ofSeconds(1));
        tracker.onRowsProcessed(ImportProgressTracker.Phase.VALIDATION, 1_001, 10_000);

        assertThat(jobs.progressValues()).containsExactly(4, 4);
    }

    private static AsyncJob job() {
        return AsyncJob.rehydrate(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                DataExchangeImportApplicationService.JOB_TYPE,
                DataExchangeImportApplicationService.BIZ_TYPE_TEMPLATE_VERSION,
                "501",
                Map.of("templateVersionId", "501"),
                3,
                null,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-test",
                NOW,
                List.of(),
                AsyncJobStatus.RUNNING,
                1,
                0,
                "running",
                Map.of(),
                null,
                NOW,
                NOW,
                null,
                NOW,
                0L
        );
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();
        private final List<Integer> progressValues = new ArrayList<>();

        @Override
        public void insert(AsyncJob job) {
            jobs.put(job.jobId(), AsyncJobSnapshots.snapshot(job));
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            AsyncJob current = jobs.get(job.jobId());
            if (current == null || !java.util.Objects.equals(current.tenantId(), job.tenantId())
                    || !java.util.Objects.equals(current.sourceAppId(), job.sourceAppId())
                    || current.versionNo() != expectedVersionNo) return false;
            jobs.put(job.jobId(), AsyncJobSnapshots.snapshot(job));
            progressValues.add(job.progressPercent());
            return true;
        }

        private List<Integer> progressValues() {
            return progressValues;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(jobs.get(jobId)).map(AsyncJobSnapshots::snapshot);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.empty();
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

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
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

}
