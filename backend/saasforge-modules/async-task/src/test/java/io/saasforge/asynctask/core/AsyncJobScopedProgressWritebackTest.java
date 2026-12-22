package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobResultWritebackService;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.asynctask.port.AsyncJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobScopedProgressWritebackTest {

    private static final Long TENANT_ID = 7L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-07-15T10:02:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private InMemoryAsyncJobRepository repository;
    private AsyncJobWritebackUseCase useCase;

    @BeforeEach
    void setUp() {
        repository = new InMemoryAsyncJobRepository();
        AsyncJobResultWritebackProcessor processor = new AsyncJobResultWritebackProcessor(
                repository,
                List.of(),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop())
        );
        useCase = new TransactionalAsyncJobResultWritebackService(
                processor,
                new AsyncJobProgressService(repository, clock),
                clock,
                new TransactionTemplate(new TestTransactionManager()),
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        repository.save(waitingCallbackJob("inv-1"));
    }

    @Test
    void progressRequiresProgressScopeAndCurrentAttemptWithMatchingInvocationEvidence() {
        assertThatThrownBy(() -> useCase.updateProgress(context(1, "inv-1", STEP_RESULT), 40, "running"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.FORBIDDEN));
        assertThatThrownBy(() -> useCase.updateProgress(context(2, "inv-1", PROGRESS), 40, "running"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.STATE_CONFLICT));
        assertThatThrownBy(() -> useCase.updateProgress(context(1, "other-invocation", PROGRESS), 40, "running"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.STATE_CONFLICT));

        AsyncJob result = useCase.updateProgress(context(1, "inv-1", PROGRESS), 40, "running");

        assertThat(result.progressPercent()).isEqualTo(40);
    }

    @Test
    void stepResultRequiresStepScopeAndAcceptsOnlyTheCurrentAttemptPrefix() {
        assertThatThrownBy(() -> updateStep(context(1, "inv-1", PROGRESS), "runtime-1-heartbeat"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.FORBIDDEN));
        assertThatThrownBy(() -> updateStep(context(2, "inv-1", STEP_RESULT), "runtime-2-heartbeat"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.STATE_CONFLICT));
        assertThatThrownBy(() -> updateStep(context(1, "inv-1", STEP_RESULT), "runtime-2-heartbeat"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.FORBIDDEN));
        assertThatThrownBy(() -> updateStep(context(1, "inv-1", STEP_RESULT), "runtime-1-../secret"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.FORBIDDEN));
        assertThatThrownBy(() -> updateStep(context(1, "inv-1", STEP_RESULT), "arbitrary-1-step"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.FORBIDDEN));

        AsyncJob runtime = updateStep(context(1, "inv-1", STEP_RESULT), "runtime-1-heartbeat");
        AsyncJob cloudFunction = updateStep(
                context(1, "inv-1", STEP_RESULT),
                "cloud-function-1-writeback-retry"
        );

        assertThat(runtime.steps()).extracting(AsyncJobStep::stepName).contains("runtime-1-heartbeat");
        assertThat(cloudFunction.steps()).extracting(AsyncJobStep::stepName)
                .contains("cloud-function-1-writeback-retry");
    }

    @Test
    void smallerLateProgressIsAnIdempotentNoOp() {
        AsyncJob advanced = useCase.updateProgress(context(1, "inv-1", PROGRESS), 70, "advanced");
        long version = advanced.versionNo();

        AsyncJob unchanged = useCase.updateProgress(context(1, "inv-1", PROGRESS), 60, "late");

        assertThat(unchanged.progressPercent()).isEqualTo(70);
        assertThat(unchanged.progressDescription()).isEqualTo("advanced");
        assertThat(unchanged.versionNo()).isEqualTo(version);
    }

    @Test
    void invocationMustBeRecordedByPrepareOrSubmitStepForTheCurrentAttempt() {
        repository.save(waitingCallbackJobWithUnrelatedEvidence());

        assertThatThrownBy(() -> useCase.updateProgress(context(1, "inv-1", PROGRESS), 30, "running"))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.STATE_CONFLICT));
    }

    @Test
    void progressMutatesAndSavesTheLockedAggregateWithoutASecondRead() {
        LockedAggregateRepository lockedRepository = new LockedAggregateRepository(waitingCallbackJob("inv-1"));
        AsyncJobWritebackUseCase lockedUseCase = useCase(lockedRepository);

        AsyncJob result = lockedUseCase.updateProgress(context(1, "inv-1", PROGRESS), 55, "running");

        assertThat(result.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(result.progressPercent()).isEqualTo(55);
        assertThat(lockedRepository.unlockedReadCount()).isZero();
        assertThat(lockedRepository.saved()).isSameAs(result);
    }

    @Test
    void stepResultMutatesAndSavesTheLockedAggregateWithoutASecondRead() {
        LockedAggregateRepository lockedRepository = new LockedAggregateRepository(waitingCallbackJob("inv-1"));
        AsyncJobWritebackUseCase lockedUseCase = useCase(lockedRepository);

        AsyncJob result = lockedUseCase.updateStepResult(
                context(1, "inv-1", STEP_RESULT),
                "runtime-1-heartbeat",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("safe", "value"),
                null
        );

        assertThat(result.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(result.steps()).extracting(AsyncJobStep::stepName).contains("runtime-1-heartbeat");
        assertThat(lockedRepository.unlockedReadCount()).isZero();
        assertThat(lockedRepository.saved()).isSameAs(result);
    }

    private AsyncJob updateStep(AsyncJobWritebackContext context, String stepName) {
        return useCase.updateStepResult(
                context,
                stepName,
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("safe", "value"),
                null
        );
    }

    private AsyncJobWritebackUseCase useCase(AsyncJobRepository jobRepository) {
        AsyncJobResultWritebackProcessor processor = new AsyncJobResultWritebackProcessor(
                jobRepository,
                List.of(),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop())
        );
        return new TransactionalAsyncJobResultWritebackService(
                processor,
                new AsyncJobProgressService(jobRepository, clock),
                clock,
                new TransactionTemplate(new TestTransactionManager()),
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
    }

    private AsyncJobWritebackContext context(
            int attempt,
            String invocationCode,
            AsyncJobWritebackOperation operation
    ) {
        return new AsyncJobWritebackContext(TENANT_ID, 1L, JOB_ID, attempt, invocationCode, Set.of(operation), NOW.minusSeconds(60), NOW.plusSeconds(60), "wb-v1");
    }

    private AsyncJob waitingCallbackJob(String invocationCode) {
        AsyncJob job = runningJob();
        job.updateStepResult(
                "prepare-cloud-function-1-1",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("invocationCode", invocationCode),
                null,
                NOW.minusSeconds(10)
        );
        job.markWaitingCallback("accepted", Map.of("invocationCode", invocationCode), NOW.minusSeconds(5));
        return job;
    }

    private AsyncJob waitingCallbackJobWithUnrelatedEvidence() {
        AsyncJob job = runningJob();
        job.updateStepResult(
                "runtime-1-started",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("invocationCode", "inv-1"),
                null,
                NOW.minusSeconds(10)
        );
        job.updateStepResult(
                "prepare-cloud-function-2-1",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("invocationCode", "inv-1"),
                null,
                NOW.minusSeconds(9)
        );
        job.markWaitingCallback("accepted", Map.of("invocationCode", "inv-1"), NOW.minusSeconds(5));
        return job;
    }

    private AsyncJob runningJob() {
        AsyncJob job = AsyncJob.create(TENANT_ID, 1L, JOB_ID, "test.writeback", "test", "biz-1", Map.of(), 3, NOW.minusSeconds(30));
        job.markRunning(NOW.minusSeconds(20));
        return job;
    }

    private static final AsyncJobWritebackOperation PROGRESS = AsyncJobWritebackOperation.PROGRESS;
    private static final AsyncJobWritebackOperation STEP_RESULT = AsyncJobWritebackOperation.STEP_RESULT;

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    private static final class LockedAggregateRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final AsyncJob locked;
        private final AsyncJob unlockedTerminal;
        private int unlockedReadCount;
        private AsyncJob saved;

        private LockedAggregateRepository(AsyncJob locked) {
            this.locked = locked;
            this.unlockedTerminal = snapshot(locked);
            this.unlockedTerminal.markSucceeded(Map.of("summary", "already done"), NOW.minusSeconds(1));
        }
        public void save(AsyncJob job) {
            saved = job;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            unlockedReadCount += 1;
            return Optional.of(unlockedTerminal).filter(job -> job.jobId().equals(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return Optional.of(locked)
                    .filter(job -> job.tenantId().equals(tenantId))
                    .filter(job -> job.jobId().equals(jobId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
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
        public List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
            return List.of();
        }

        private int unlockedReadCount() {
            return unlockedReadCount;
        }

        private AsyncJob saved() {
            return saved;
        }

        private static AsyncJob snapshot(AsyncJob job) {
            return AsyncJob.rehydrate(job.tenantId(), job.sourceAppId(), job.jobId(), job.requestedBy(), job.jobType(), job.bizType(), job.bizId(), job.payload(), job.maxAttempts(), job.idempotencyKey(), job.triggerMode(), job.priority(), job.timeoutAt(), job.traceId(), job.createdAt(), job.steps(), job.status(), job.attempts(), job.progressPercent(), job.progressDescription(), job.resultPayload(), job.lastError(), job.nextRunAt(), job.startedAt(), job.finishedAt(), job.updatedAt(), job.versionNo());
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
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new UnsupportedOperationException("test fixture does not support claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new UnsupportedOperationException("test fixture does not support pageVisible");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new UnsupportedOperationException("test fixture does not support pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(Long tenantId, Long sourceAppId, java.util.Set<String> jobTypes, java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses, java.time.Instant cutoff, java.time.Instant cursorAt, Long cursorId, int limit, Long excludedJobId) {
            throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut");
        }
}
}
