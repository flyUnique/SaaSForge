package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobResultWritebackService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobResultWritebackProcessorTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 71L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-07-15T10:02:00Z");
    private static final Map<String, Object> RAW_RESULT = Map.of("secret", "raw-value");
    private static final String JOB_TRACE_ID = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private InMemoryAsyncJobRepository repository;
    private RecordingHandler handler;
    private RecordingHandler unrelatedHandler;
    private AsyncJobWritebackUseCase useCase;

    @BeforeEach
    void setUp() {
        repository = new InMemoryAsyncJobRepository();
        handler = new RecordingHandler("test.writeback");
        unrelatedHandler = new RecordingHandler("other.writeback");
        useCase = useCase(repository, new TransactionTemplate(new RecordingTransactionManager()), List.of(
                unrelatedHandler,
                handler
        ));
        repository.save(waitingCallbackJob());
    }

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @Test
    void casFailureNeverDispatchesCompletionHooks() {
        var rejectedRepository = org.mockito.Mockito.mock(AsyncJobRepository.class);
        org.mockito.Mockito.when(rejectedRepository.findByIdForUpdate(TENANT_ID, SOURCE_APP_ID, JOB_ID))
                .thenAnswer(invocation -> Optional.of(waitingCallbackJob()));
        AtomicInteger hooks = new AtomicInteger();
        var transitions = new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(new io.saasforge.asynctask.port.AsyncJobHook() {
                    @Override public void onSucceeded(AsyncJob job) { hooks.incrementAndGet(); }
                })));
        var processor = new AsyncJobResultWritebackProcessor(rejectedRepository, List.of(handler), transitions);
        assertThatThrownBy(() -> processor.writeResult(command("digest")))
                .isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        assertThat(hooks).hasValue(0);
    }

    @Test
    void currentWaitingCallbackDispatchesByJobTypeAndStoresOnlySafeEvidence() {
        AsyncJob result = useCase.writeResult(command("sha256:same"));

        assertThat(handler.seenRawPayload()).containsEntry("result", RAW_RESULT);
        assertThat(handler.seenTraceIds()).containsExactly(JOB_TRACE_ID);
        assertThat(unrelatedHandler.handleCount()).isZero();
        assertThat(result.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(result.steps()).filteredOn(step -> step.stepName().equals("writeback-cloud-function-1"))
                .singleElement()
                .satisfies(step -> assertThat(step.resultPayload())
                        .containsEntry("runtimeRequestId", "runtime-1")
                        .containsEntry("invocationCode", "inv-1")
                        .containsEntry("writebackDigest", "sha256:same")
                        .containsEntry("writtenBackAt", NOW)
                        .doesNotContainKeys("result", "token", "credentialLease", "checkpoint"));
    }

    @Test
    void runningJobWithMatchingInvocationReturnsCallbackNotReady() {
        repository.save(runningJob());

        assertThatThrownBy(() -> useCase.writeResult(command("sha256:same")))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.CALLBACK_NOT_READY));
        assertThat(handler.handleCount()).isZero();
    }

    @Test
    void sourceAppMismatchIsRejectedByScopedLockQueryWithoutInvokingHandlerOrWriting() {
        AsyncJobWritebackCommand mismatched = new AsyncJobWritebackCommand(
                new AsyncJobWritebackContext(
                        TENANT_ID, 72L, JOB_ID, 1, "inv-1", java.util.Set.of(AsyncJobWritebackOperation.RESULT),
                        NOW.minusSeconds(60), NOW.plusSeconds(60), "wb-v1"
                ),
                Map.of("result", RAW_RESULT), "sha256:mismatch", NOW
        );

        assertThatThrownBy(() -> useCase.writeResult(mismatched))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        error -> assertThat(error.failure()).isEqualTo(AsyncJobWritebackFailure.GONE));
        assertThat(handler.handleCount()).isZero();
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
    }

    @Test
    void sameDigestIsIdempotentButDifferentDigestConflicts() {
        useCase.writeResult(command("sha256:first"));

        assertThat(useCase.writeResult(command("sha256:first")).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThatThrownBy(() -> useCase.writeResult(command("sha256:other")))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.DIGEST_CONFLICT));
        assertThat(handler.handleCount()).isEqualTo(1);
    }

    @Test
    void concurrentSameDigestRunsHandlerOnceAndBothRequestsSucceed() throws Exception {
        ConcurrentLockingRepository concurrentRepository = new ConcurrentLockingRepository(waitingCallbackJob());
        RecordingHandler concurrentHandler = new RecordingHandler("test.writeback");
        AsyncJobWritebackUseCase concurrentUseCase = useCase(
                concurrentRepository,
                new TransactionTemplate(new RecordingTransactionManager()),
                List.of(concurrentHandler)
        );

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<AsyncJob> first = executor.submit(() -> concurrentUseCase.writeResult(command("sha256:same")));
            Future<AsyncJob> second = executor.submit(() -> concurrentUseCase.writeResult(command("sha256:same")));

            assertThat(first.get().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertThat(second.get().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        }
        assertThat(concurrentHandler.handleCount()).isEqualTo(1);
    }

    @Test
    void concurrentDifferentDigestMutatesOnceAndRejectsTheConflictingRequest() throws Exception {
        ConcurrentLockingRepository concurrentRepository = new ConcurrentLockingRepository(waitingCallbackJob());
        RecordingHandler concurrentHandler = new RecordingHandler("test.writeback");
        AsyncJobWritebackUseCase concurrentUseCase = useCase(
                concurrentRepository,
                new TransactionTemplate(new RecordingTransactionManager()),
                List.of(concurrentHandler)
        );

        List<WritebackOutcome> outcomes;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<WritebackOutcome> first = executor.submit(
                    () -> invoke(concurrentUseCase, command("sha256:first"))
            );
            Future<WritebackOutcome> second = executor.submit(
                    () -> invoke(concurrentUseCase, command("sha256:other"))
            );
            outcomes = List.of(first.get(), second.get());
        }

        assertThat(outcomes).filteredOn(WritebackOutcome::succeeded).hasSize(1);
        assertThat(outcomes).extracting(WritebackOutcome::failure)
                .containsExactlyInAnyOrder(null, AsyncJobWritebackFailure.DIGEST_CONFLICT);
        assertThat(concurrentHandler.handleCount()).isEqualTo(1);
    }

    @Test
    void missingHandlerFailsBeforeRawPayloadCanBeInterpreted() {
        repository.save(waitingCallbackJob("unknown.writeback"));

        assertThatThrownBy(() -> useCase.writeResult(command("sha256:same")))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.HANDLER_NOT_FOUND));
        assertThat(handler.handleCount()).isZero();
    }

    @Test
    void terminalJobWithoutMatchingDigestIsGone() {
        AsyncJob job = waitingCallbackJob();
        new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop())
                .apply(job, AsyncJobResult.success(Map.of("summary", "done")));
        repository.save(job);

        assertThatThrownBy(() -> useCase.writeResult(command("sha256:same")))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.GONE));
        assertThat(handler.handleCount()).isZero();
    }

    @Test
    void asyncJobSaveFailureRollsBackRealJdbcBusinessMutation() {
        ThrowingSaveRepository throwingRepository = new ThrowingSaveRepository(waitingCallbackJob());
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:async_job_writeback_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("create table business_effect (effect_id bigint primary key, effect_value varchar(64))");
        TransactionTemplate transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JdbcBusinessHandler transactionalHandler = new JdbcBusinessHandler(jdbcTemplate);
        AsyncJobWritebackUseCase transactionalUseCase = useCase(
                throwingRepository,
                transactionTemplate,
                List.of(transactionalHandler)
        );

        assertThatThrownBy(() -> transactionalUseCase.writeResult(command("sha256:same")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("task save failed");

        assertThat(jdbcTemplate.queryForObject("select count(*) from business_effect", Integer.class)).isZero();
    }

    private AsyncJobWritebackUseCase useCase(
            AsyncJobRepository jobRepository,
            TransactionTemplate transactionTemplate,
            List<AsyncJobResultWritebackHandler> handlers
    ) {
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                AsyncHookDispatcher.noop()
        );
        AsyncJobResultWritebackProcessor processor = new AsyncJobResultWritebackProcessor(
                jobRepository,
                handlers,
                transitionService
        );
        return new TransactionalAsyncJobResultWritebackService(
                processor,
                new AsyncJobProgressService(jobRepository, clock),
                clock,
                transactionTemplate,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
    }

    private AsyncJobWritebackCommand command(String digest) {
        return new AsyncJobWritebackCommand(
                context(AsyncJobWritebackOperation.RESULT),
                Map.of(
                        "result", RAW_RESULT,
                        "token", "must-not-persist",
                        "credentialLease", "must-not-persist",
                        "checkpoint", "must-not-persist"
                ),
                digest,
                NOW
        );
    }

    private static WritebackOutcome invoke(
            AsyncJobWritebackUseCase target,
            AsyncJobWritebackCommand command
    ) {
        try {
            target.writeResult(command);
            return new WritebackOutcome(true, null);
        } catch (AsyncJobWritebackException exception) {
            return new WritebackOutcome(false, exception.failure());
        }
    }

    private AsyncJobWritebackContext context(AsyncJobWritebackOperation operation) {
        return new AsyncJobWritebackContext(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                1,
                "inv-1",
                java.util.Set.of(operation),
                NOW.minusSeconds(60),
                NOW.plusSeconds(60),
                "wb-v1"
        );
    }

    private AsyncJob waitingCallbackJob() {
        return waitingCallbackJob("test.writeback");
    }

    private AsyncJob waitingCallbackJob(String jobType) {
        AsyncJob job = runningJob(jobType);
        job.markWaitingCallback("accepted", Map.of("invocationCode", "inv-1"), NOW.minusSeconds(5));
        return job;
    }

    private AsyncJob runningJob() {
        return runningJob("test.writeback");
    }

    private AsyncJob runningJob(String jobType) {
        AsyncJob job = AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                jobType,
                "test",
                "biz-1",
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                JOB_TRACE_ID,
                NOW.minusSeconds(30)
        );
        job.markRunning(NOW.minusSeconds(20));
        job.updateStepResult(
                "submit-cloud-function-1-1",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("submissionState", "ACCEPTED", "invocationCode", "inv-1"),
                null,
                NOW.minusSeconds(10)
        );
        return job;
    }

    private static final class RecordingHandler implements AsyncJobResultWritebackHandler {

        private final String jobType;
        private Map<String, Object> seenRawPayload = Map.of();
        private final AtomicInteger handleCount = new AtomicInteger();
        private final List<String> seenTraceIds = new ArrayList<>();

        private RecordingHandler(String jobType) {
            this.jobType = jobType;
        }

        @Override
        public String jobType() {
            return jobType;
        }

        @Override
        public String evidenceStepName(AsyncJobWritebackContext context) {
            return "writeback-cloud-function-" + context.attempt();
        }

        @Override
        public AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command) {
            handleCount.incrementAndGet();
            seenTraceIds.add(TraceContext.currentTraceId());
            seenRawPayload = command.rawResultPayload();
            return new AsyncJobWritebackDecision(
                    AsyncJobResult.success(Map.of("summary", "done")),
                    Map.of("runtimeRequestId", "runtime-1")
            );
        }

        private Map<String, Object> seenRawPayload() {
            return seenRawPayload;
        }

        private int handleCount() {
            return handleCount.get();
        }

        private List<String> seenTraceIds() {
            return seenTraceIds;
        }
    }

    private static final class JdbcBusinessHandler implements AsyncJobResultWritebackHandler {

        private final JdbcTemplate jdbcTemplate;

        private JdbcBusinessHandler(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        @Override
        public String jobType() {
            return "test.writeback";
        }

        @Override
        public String evidenceStepName(AsyncJobWritebackContext context) {
            return "writeback-cloud-function-" + context.attempt();
        }

        @Override
        public AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command) {
            jdbcTemplate.update(
                    "insert into business_effect (effect_id, effect_value) values (?, ?)",
                    1L,
                    "mutated"
            );
            return new AsyncJobWritebackDecision(
                    AsyncJobResult.success(Map.of("summary", "done")),
                    Map.of("runtimeRequestId", "runtime-1")
            );
        }
    }

    private record WritebackOutcome(boolean succeeded, AsyncJobWritebackFailure failure) {
    }

    private static final class ConcurrentLockingRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final CyclicBarrier unlockedReadBarrier = new CyclicBarrier(2);
        private final ReentrantLock rowLock = new ReentrantLock();
        private AsyncJob stored;

        private ConcurrentLockingRepository(AsyncJob stored) {
            this.stored = snapshot(stored);
        }
        public synchronized void save(AsyncJob job) {
            stored = snapshot(job);
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            await(unlockedReadBarrier);
            synchronized (this) {
                return Optional.of(stored)
                        .filter(job -> job.jobId().equals(jobId))
                        .map(ConcurrentLockingRepository::snapshot);
            }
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
            rowLock.lock();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    rowLock.unlock();
                }
            });
            synchronized (this) {
                return Optional.of(stored)
                        .filter(job -> job.jobId().equals(jobId))
                        .filter(job -> job.tenantId().equals(tenantId))
                        .map(ConcurrentLockingRepository::snapshot);
            }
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

        private static void await(CyclicBarrier barrier) {
            try {
                barrier.await();
            } catch (Exception exception) {
                throw new IllegalStateException("concurrent test barrier failed", exception);
            }
        }

        private static AsyncJob snapshot(AsyncJob job) {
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
                    job.versionNo()
            );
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

    private static final class ThrowingSaveRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final AsyncJob job;

        private ThrowingSaveRepository(AsyncJob job) {
            this.job = job;
        }
        public void save(AsyncJob job) {
            throw new IllegalStateException("task save failed");
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.of(job).filter(candidate -> candidate.jobId().equals(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(candidate -> candidate.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return Optional.of(job)
                    .filter(candidate -> candidate.jobId().equals(jobId))
                    .filter(candidate -> candidate.tenantId().equals(tenantId));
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

    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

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
}
