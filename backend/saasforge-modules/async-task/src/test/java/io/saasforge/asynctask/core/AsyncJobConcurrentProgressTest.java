package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobWaitingCallbackPreparationService;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobConcurrentProgressTest {

    private static final Long TENANT_ID = 2L;
    private static final Long JOB_ID = 9030L;

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-15T00:00:00Z"), ZoneOffset.UTC);
    private InMemoryAsyncJobRepository repository;
    private AsyncJobProgressService progress;
    private RecordingHandler handler;
    private AsyncJobWorker worker;

    @BeforeEach
    void setUp() {
        repository = new InMemoryAsyncJobRepository();
        new AsyncJobService(
                repository,
                () -> JOB_ID,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        ).submit(new SubmitAsyncJobCommand(TENANT_ID, 1L, "data_exchange_import", "data_exchange_template_version", "3001", Map.of("templateVersionId", "3001"), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5)));
        progress = new AsyncJobProgressService(repository, clock);
        handler = new RecordingHandler();
        worker = new AsyncJobWorker(repository, List.of(handler), clock, Duration.ofMinutes(1));
    }

    @Test
    void workerCompletionMergesStepPersistedDuringHandlerExecution() {
        handler.onHandle(job -> progress.updateStepResult(job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                "validate:rows",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("processedRows", 1000),
                null));

        worker.runById(JOB_ID);

        AsyncJob stored = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(stored.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("validate:rows");
    }

    @Test
    void staleExpectedVersionCannotOverwriteNewerProgress() {
        AsyncJob stale = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        progress.updateProgress(TENANT_ID,
                1L,
                JOB_ID,
                50,
                "validated 1000 rows");
        stale.updateProgress(10, "stale", clock.instant());

        assertThat(repository.updateIfVersionMatches(stale, 0L)).isFalse();
    }

    @Test
    void progressCannotMoveBackwardWithinOneAttempt() {
        progress.updateProgress(TENANT_ID,
                1L,
                JOB_ID,
                50,
                "validated 1000 rows");

        assertThatThrownBy(() -> progress.updateProgress(TENANT_ID,
                1L,
                JOB_ID,
                49,
                "stale progress"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workerDelegatesPreparedWaitToCoordinatorWithHandlerSteps() {
        DirectJobRepository directRepository = new DirectJobRepository(timedJob());
        PreparationHook hook = new PreparationHook("data_exchange_import");
        AsyncJobWorker preparedWorker = workerWithPreparationCoordinator(
                directRepository,
                List.of(handler("data_exchange_import", job -> {
                    job.addStep(AsyncJobStep.succeeded("handler.stage", Map.of("stage", "EXTRACT")));
                    return AsyncJobResult.waitingForPreparedCallback(
                            "waiting for provider",
                            Map.of("stage", "EXTRACT"),
                            new AsyncJobWaitingCallbackPreparation("file_parse", Map.of("stage", "EXTRACT"))
                    );
                })),
                hook
        );

        assertThat(preparedWorker.runById(JOB_ID)).isTrue();

        AsyncJob stored = directRepository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(stored.attempts()).isEqualTo(1);
        assertThat(stored.steps()).extracting(AsyncJobStep::stepName)
                .containsExactly("handler.stage", "prepare.callback");
        assertThat(hook.preparedAttempt).isEqualTo(1);
        assertThat(hook.prepareCalls).isEqualTo(1);
        assertThat(directRepository.updateCalls).isEqualTo(1);
    }

    @Test
    void workerCancelsAtSafePointWhenCancellationArrivesDuringHandler() {
        DirectJobRepository directRepository = new DirectJobRepository(timedJob());
        RecordingHook hook = new RecordingHook();
        AsyncJobWorker cancellingWorker = new AsyncJobWorker(
                directRepository,
                List.of(handler("data_exchange_import", job -> {
                    job.addStep(AsyncJobStep.succeeded("handler.stage", Map.of("stage", "EXTRACT")));
                    AsyncJob current = directRepository.findById(TENANT_ID, JOB_ID).orElseThrow();
                    current.requestCancellation(clock.instant());
                    directRepository.save(current);
                    return AsyncJobResult.success(Map.of("processedRows", 1000));
                })),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook))
        );

        assertThat(cancellingWorker.runById(JOB_ID)).isTrue();

        AsyncJob stored = directRepository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(stored.steps()).extracting(AsyncJobStep::stepName).containsExactly("handler.stage");
        assertThat(hook.events).isEmpty();
    }

    @Test
    void coordinatorCancelsPreparedWaitWhenCancellationArrivesBeforeItsLock() {
        DirectJobRepository delegate = new DirectJobRepository(timedJob());
        CancellationOnPreparationLockRepository racingRepository =
                new CancellationOnPreparationLockRepository(delegate, clock);
        PreparationHook hook = new PreparationHook("data_exchange_import");
        AsyncJobWorker preparedWorker = workerWithPreparationCoordinator(
                racingRepository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.waitingForPreparedCallback(
                        "waiting for provider",
                        Map.of("stage", "EXTRACT"),
                        new AsyncJobWaitingCallbackPreparation("file_parse", Map.of("stage", "EXTRACT"))
                ))),
                hook
        );

        assertThat(preparedWorker.runById(JOB_ID)).isTrue();

        AsyncJob stored = racingRepository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(stored.cancellationRequestedAt()).isEqualTo(clock.instant());
        assertThat(hook.prepareCalls).isZero();
    }

    @Test
    void workerPersistsExplicitCancelledHandlerResultWithoutRetry() {
        AsyncJobWorker cancellingWorker = new AsyncJobWorker(
                repository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.cancelled("handler stopped safely"))),
                clock,
                Duration.ofMinutes(1)
        );

        assertThat(cancellingWorker.runById(JOB_ID)).isTrue();

        AsyncJob stored = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(stored.nextRunAt()).isEqualTo(clock.instant());
    }

    @Test
    void workerKeepsLegacyCallbackWaitOnOrdinaryTransitionPath() {
        AsyncJobWorker callbackWorker = new AsyncJobWorker(
                repository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.waitingForCallback(
                        "waiting for provider", Map.of("stage", "EXTRACT")
                ))),
                clock,
                Duration.ofMinutes(1)
        );

        assertThat(callbackWorker.runById(JOB_ID)).isTrue();

        AsyncJob stored = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(stored.resultPayload()).containsEntry("stage", "EXTRACT");
    }

    @Test
    void workerDoesNotDispatchSuccessHookWhenCancellationWinsTransitionCas() {
        DirectJobRepository directRepository = new DirectJobRepository(timedJob());
        directRepository.cancellationWinsNextUpdate();
        RecordingHook hook = new RecordingHook();
        AsyncJobWorker cancellingWorker = new AsyncJobWorker(
                directRepository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.success(Map.of("processedRows", 1000)))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook))
        );

        assertThat(cancellingWorker.runById(JOB_ID)).isTrue();

        assertThat(directRepository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.events).isEmpty();
    }

    @Test
    void workerDoesNotDispatchRetryHookWhenCancellationWinsTransitionCas() {
        DirectJobRepository directRepository = new DirectJobRepository(timedJob(3));
        directRepository.cancellationWinsNextUpdate();
        RecordingHook hook = new RecordingHook();
        AsyncJobWorker cancellingWorker = new AsyncJobWorker(
                directRepository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.failure("remote unavailable"))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook))
        );

        assertThat(cancellingWorker.runById(JOB_ID)).isTrue();

        assertThat(directRepository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.events).isEmpty();
    }

    @Test
    void workerDoesNotDispatchFailureHookWhenCancellationWinsTransitionCas() {
        DirectJobRepository directRepository = new DirectJobRepository(timedJob(1));
        directRepository.cancellationWinsNextUpdate();
        RecordingHook hook = new RecordingHook();
        AsyncJobWorker cancellingWorker = new AsyncJobWorker(
                directRepository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.permanentFailure("provider rejected"))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook))
        );

        assertThat(cancellingWorker.runById(JOB_ID)).isTrue();

        assertThat(directRepository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.events).isEmpty();
    }

    @Test
    void workerDispatchesSuccessHookAfterSuccessfulTransitionCas() {
        DirectJobRepository directRepository = new DirectJobRepository(timedJob());
        RecordingHook hook = new RecordingHook();
        AsyncJobWorker successfulWorker = new AsyncJobWorker(
                directRepository,
                List.of(handler("data_exchange_import", job -> AsyncJobResult.success(Map.of("processedRows", 1000)))),
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(hook))
        );

        assertThat(successfulWorker.runById(JOB_ID)).isTrue();

        assertThat(directRepository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(hook.events).containsExactly("SUCCEEDED");
    }

    private AsyncJobWorker workerWithPreparationCoordinator(
            AsyncJobRepository targetRepository,
            List<AsyncJobHandler> handlers,
            PreparationHook hook
    ) {
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                AsyncHookDispatcher.noop()
        );
        TransactionalAsyncJobWaitingCallbackPreparationService coordinator =
                new TransactionalAsyncJobWaitingCallbackPreparationService(
                        targetRepository,
                        new AsyncJobWaitingCallbackPreparationRegistry(List.of(hook)),
                        transitionService,
                        clock,
                        transactionTemplate()
                );
        return new AsyncJobWorker(
                targetRepository,
                handlers,
                clock,
                transitionService,
                AsyncHookDispatcher.noop(),
                AsyncJobMetrics.noop(),
                coordinator
        );
    }

    private static TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(
                    Object transaction,
                    org.springframework.transaction.TransactionDefinition definition
            ) {
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
            }
        });
    }

    private static AsyncJobHandler handler(String jobType, java.util.function.Function<AsyncJob, AsyncJobResult> action) {
        return new AsyncJobHandler() {
            @Override
            public String jobType() {
                return jobType;
            }

            @Override
            public AsyncJobResult handle(AsyncJob job) {
                return action.apply(job);
            }
        };
    }

    private AsyncJob timedJob() {
        return timedJob(3);
    }

    private AsyncJob timedJob(int maxAttempts) {
        return AsyncJob.create(TENANT_ID, 1L, JOB_ID, "data_exchange_import", "data_exchange_template_version", "3001", Map.of("templateVersionId", "3001"), maxAttempts, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5), null, clock.instant());
    }

    private static final class PreparationHook implements AsyncJobWaitingCallbackPreparationHook {
        private final String jobType;
        private int prepareCalls;
        private int preparedAttempt;

        private PreparationHook(String jobType) {
            this.jobType = jobType;
        }

        @Override
        public String jobType() {
            return jobType;
        }

        @Override
        public AsyncJobWaitingCallbackPrepared prepare(
                AsyncJob job,
                AsyncJobWaitingCallbackPreparation preparation,
                Instant now
        ) {
            prepareCalls += 1;
            preparedAttempt = job.attempts();
            return new AsyncJobWaitingCallbackPrepared("prepare.callback", Map.of("receiptId", "receipt-1"));
        }

        @Override
        public void cancel(AsyncJob job, Instant now) {
        }
    }

    private static final class RecordingHook implements io.saasforge.asynctask.port.AsyncJobHook {
        private final List<String> events = new java.util.ArrayList<>();

        @Override
        public void onSucceeded(AsyncJob job) {
            events.add("SUCCEEDED");
        }

        @Override
        public void onFailed(AsyncJob job) {
            events.add("FAILED");
        }

        @Override
        public void onRetryScheduled(AsyncJob job) {
            events.add("RETRY");
        }
    }

    private static final class CancellationOnPreparationLockRepository implements AsyncJobRepository {
        private final DirectJobRepository delegate;
        private final Clock clock;
        private boolean cancellationInjected;

        private CancellationOnPreparationLockRepository(DirectJobRepository delegate, Clock clock) {
            this.delegate = delegate;
            this.clock = clock;
        }
        public void save(AsyncJob job) {
            delegate.save(job);
        }

        @Override
        public void insert(AsyncJob job) {
            delegate.insert(job);
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            return delegate.updateIfVersionMatches(job, expectedVersionNo);
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return delegate.findById(jobId);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return delegate.findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            if (!cancellationInjected) {
                AsyncJob current = delegate.findById(tenantId, jobId).orElseThrow();
                current.requestCancellation(clock.instant());
                delegate.save(current);
                cancellationInjected = true;
            }
            return delegate.findByIdForUpdate(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return delegate.findByIdempotencyKey(executionScope, tenantId, sourceAppId, idempotencyKey);
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return delegate.findNextRunnable(now);
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return delegate.findRunnable(now, limit);
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return delegate.findRunnable(tenantId, now, limit);
        }

        @Override
        public Optional<AsyncJob> claimById(Long jobId, Instant now) {
            return delegate.claimById(jobId, now);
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

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class DirectJobRepository implements AsyncJobRepository {
        private AsyncJob job;
        private int updateCalls;
        private boolean cancellationWinsNextUpdate;

        private DirectJobRepository(AsyncJob job) {
            this.job = job;
        }
        public void save(AsyncJob job) {
            this.job = copy(job);
        }

        @Override
        public void insert(AsyncJob job) {
            this.job = copy(job);
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            updateCalls += 1;
            if (cancellationWinsNextUpdate) {
                this.job.requestCancellation(Instant.EPOCH);
                cancellationWinsNextUpdate = false;
                return false;
            }
            if (this.job.versionNo() != expectedVersionNo) {
                return false;
            }
            this.job = copy(job);
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return job.jobId().equals(jobId) ? Optional.of(copy(job)) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return job.tenantId().equals(tenantId) && job.jobId().equals(jobId)
                    ? Optional.of(copy(job))
                    : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findByIdForUpdate(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> java.util.Objects.equals(sourceAppId, job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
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
        public Optional<AsyncJob> claimById(Long jobId, Instant now) {
            if (!job.jobId().equals(jobId) || !job.runnableAt(now)) {
                return Optional.empty();
            }
            job.markRunning(now);
            return Optional.of(copy(job));
        }

        private void cancellationWinsNextUpdate() {
            cancellationWinsNextUpdate = true;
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
                    job.cancellationRequestedAt()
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

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class RecordingHandler implements AsyncJobHandler {

        private Consumer<AsyncJob> action = job -> {
        };

        @Override
        public String jobType() {
            return "data_exchange_import";
        }

        @Override
        public AsyncJobResult handle(AsyncJob job) {
            action.accept(job);
            return AsyncJobResult.success(Map.of("processedRows", 1000));
        }

        private void onHandle(Consumer<AsyncJob> action) {
            this.action = action;
        }
    }
}
