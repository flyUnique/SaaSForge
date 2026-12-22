package io.saasforge.asynctask.adapter.transaction;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionalAsyncJobContinuationTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 71L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void continuationWithTransactionAwareTriggerCommitsBeforeTriggeringAndDoesNotTriggerDuplicateDigest() {
        ContinuationDatabase database = new ContinuationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        RecordingContinuationHandler handler = new RecordingContinuationHandler(database, AsyncJobResult.continueExecution(Map.of()));
        RecordingTrigger trigger = new RecordingTrigger(database);
        AsyncJobWritebackUseCase useCase = useCase(
                repository,
                database.transactionTemplate(),
                handler,
                new SpringTransactionAwareAsyncJobTrigger(trigger)
        );

        AsyncJob continued = useCase.writeResult(command("sha256:first", 1));
        AsyncJob duplicate = useCase.writeResult(command("sha256:first", 1));

        assertThat(continued.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(duplicate.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(continued.attempts()).isEqualTo(1);
        assertThat(handler.handleCount()).isEqualTo(1);
        assertThat(database.committedReceiptCount()).isEqualTo(1);
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.PENDING.name());
        assertThat(trigger.triggerCount()).isEqualTo(1);
        assertThat(trigger.sawCommittedPendingJob()).isTrue();
    }

    @Test
    void differentDigestConflictsAfterContinuationWithoutInvokingTheHandlerAgain() {
        ContinuationDatabase database = new ContinuationDatabase();
        RecordingContinuationHandler handler = new RecordingContinuationHandler(database, AsyncJobResult.continueExecution(Map.of()));
        AsyncJobWritebackUseCase useCase = useCase(
                new JdbcProjectionRepository(database, waitingCallbackJob()),
                database.transactionTemplate(),
                handler,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );

        useCase.writeResult(command("sha256:first", 1));

        assertThatThrownBy(() -> useCase.writeResult(command("sha256:other", 1)))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        error -> assertThat(error.failure()).isEqualTo(AsyncJobWritebackFailure.DIGEST_CONFLICT));
        assertThat(handler.handleCount()).isEqualTo(1);
    }

    @Test
    void continuationRejectsStaleAttemptTerminalStatesAndMissingPreparationEvidence() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        RecordingContinuationHandler handler = new RecordingContinuationHandler(null, AsyncJobResult.continueExecution(Map.of()));
        AsyncJobWritebackUseCase useCase = useCase(
                repository,
                transactionTemplate(),
                handler,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );

        repository.save(waitingCallbackJob());
        assertFailure(useCase, command("sha256:stale", 2), AsyncJobWritebackFailure.STATE_CONFLICT);

        AsyncJob cancelled = waitingCallbackJob();
        cancelled.requestCancellation(NOW.minusSeconds(1));
        repository.save(cancelled);
        assertFailure(useCase, command("sha256:cancelled", 1), AsyncJobWritebackFailure.GONE);

        AsyncJob timedOut = waitingCallbackJob();
        timedOut.markTimedOut("callback timed out", NOW.minusSeconds(1));
        repository.save(timedOut);
        assertFailure(useCase, command("sha256:timeout", 1), AsyncJobWritebackFailure.GONE);

        AsyncJob succeeded = waitingCallbackJob();
        new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop())
                .apply(succeeded, AsyncJobResult.success(Map.of()));
        repository.save(succeeded);
        assertFailure(useCase, command("sha256:succeeded", 1), AsyncJobWritebackFailure.GONE);

        repository.save(waitingCallbackJobWithoutPreparationEvidence());
        assertFailure(useCase, command("sha256:missing", 1), AsyncJobWritebackFailure.STATE_CONFLICT);
        assertThat(handler.handleCount()).isZero();
    }

    @Test
    void continuationLeavesAttemptsForTheNextWorkerClaim() {
        InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
        AsyncJobWritebackUseCase useCase = useCase(
                repository,
                transactionTemplate(),
                new RecordingContinuationHandler(null, AsyncJobResult.continueExecution(Map.of())),
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        repository.save(waitingCallbackJob());

        AsyncJob continued = useCase.writeResult(command("sha256:first", 1));
        AsyncJob claimed = repository.claimById(JOB_ID, NOW).orElseThrow();

        assertThat(continued.attempts()).isEqualTo(1);
        assertThat(claimed.attempts()).isEqualTo(2);
        assertThat(claimed.status()).isEqualTo(AsyncJobStatus.RUNNING);
    }

    @Test
    void rollbackOnlyContinuationDoesNotTrigger() {
        ContinuationDatabase database = new ContinuationDatabase();
        RecordingTrigger trigger = new RecordingTrigger(database);
        AsyncJobWritebackUseCase useCase = useCase(
                new JdbcProjectionRepository(database, waitingCallbackJob()),
                new RollbackOnlyTransactionTemplate(database.transactionManager()),
                new RecordingContinuationHandler(database, AsyncJobResult.continueExecution(Map.of())),
                trigger
        );

        useCase.writeResult(command("sha256:rollback", 1));

        assertThat(database.committedReceiptCount()).isZero();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK.name());
        assertThat(trigger.triggerCount()).isZero();
    }

    @Test
    void continuationWithTransactionAwareTriggerJoinedToOuterTransactionTriggersAfterOuterCommit() {
        ContinuationDatabase database = new ContinuationDatabase();
        RecordingTrigger trigger = new RecordingTrigger(database);
        AsyncJobWritebackUseCase useCase = useCase(
                new JdbcProjectionRepository(database, waitingCallbackJob()),
                database.transactionTemplate(),
                new RecordingContinuationHandler(database, AsyncJobResult.continueExecution(Map.of())),
                new SpringTransactionAwareAsyncJobTrigger(trigger)
        );

        database.transactionTemplate().execute(status -> {
            AsyncJob continued = useCase.writeResult(command("sha256:outer", 1));

            assertThat(continued.status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(trigger.triggerCount()).isZero();
            assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK.name());
            return null;
        });

        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.PENDING.name());
        assertThat(trigger.triggerCount()).isEqualTo(1);
        assertThat(trigger.sawCommittedPendingJob()).isTrue();
    }

    @Test
    void handlerReceiptAndJobEvidenceRollBackWhenContinuationTransitionFails() {
        ContinuationDatabase database = new ContinuationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        RecordingContinuationHandler handler = new RecordingContinuationHandler(
                database,
                AsyncJobResult.waitingForCallback("still waiting", Map.of())
        );
        AsyncJobWritebackUseCase useCase = useCase(repository, database.transactionTemplate(), handler, io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());

        assertThatThrownBy(() -> useCase.writeResult(command("sha256:transition", 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("only a running async job can wait for callback");

        assertThat(database.committedReceiptCount()).isZero();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK.name());
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().steps())
                .noneMatch(step -> step.stepName().equals("writeback-cloud-function-1"));
    }

    @Test
    void handlerReceiptAndJobEvidenceRollBackWhenContinuationSaveFails() {
        ContinuationDatabase database = new ContinuationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        repository.failSave = true;
        RecordingContinuationHandler handler = new RecordingContinuationHandler(database, AsyncJobResult.continueExecution(Map.of()));
        AsyncJobWritebackUseCase useCase = useCase(repository, database.transactionTemplate(), handler, io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());

        assertThatThrownBy(() -> useCase.writeResult(command("sha256:save", 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("job save failed");

        assertThat(database.committedReceiptCount()).isZero();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK.name());
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().steps())
                .noneMatch(step -> step.stepName().equals("writeback-cloud-function-1"));
    }

    private AsyncJobWritebackUseCase useCase(
            AsyncJobRepository repository,
            TransactionTemplate transactionTemplate,
            AsyncJobResultWritebackHandler handler,
            AsyncJobTrigger trigger
    ) {
        AsyncJobResultWritebackProcessor processor = new AsyncJobResultWritebackProcessor(
                repository,
                List.of(handler),
                new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop())
        );
        return new TransactionalAsyncJobResultWritebackService(
                processor,
                new AsyncJobProgressService(repository, clock),
                clock,
                transactionTemplate,
                trigger
        );
    }

    private static TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) {
            }
        });
    }

    private static void assertFailure(
            AsyncJobWritebackUseCase useCase,
            AsyncJobWritebackCommand command,
            AsyncJobWritebackFailure expectedFailure
    ) {
        assertThatThrownBy(() -> useCase.writeResult(command))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        error -> assertThat(error.failure()).isEqualTo(expectedFailure));
    }

    private static AsyncJobWritebackCommand command(String digest, int attempt) {
        return new AsyncJobWritebackCommand(
                new AsyncJobWritebackContext(
                        TENANT_ID, SOURCE_APP_ID, JOB_ID, attempt, "inv-1",
                        Set.of(AsyncJobWritebackOperation.RESULT), NOW.minusSeconds(60), NOW.plusSeconds(60), "wb-v1"
                ),
                Map.of("result", "safe"),
                digest,
                NOW
        );
    }

    private static AsyncJob waitingCallbackJob() {
        return waitingCallbackJob(List.of(AsyncJobStep.succeeded(
                "prepare-cloud-function-1-1",
                Map.of("invocationCode", "inv-1")
        )));
    }

    private static AsyncJob waitingCallbackJobWithoutPreparationEvidence() {
        return waitingCallbackJob(List.of());
    }

    private static AsyncJob waitingCallbackJob(List<AsyncJobStep> steps) {
        return AsyncJob.rehydrate(
                TENANT_ID, SOURCE_APP_ID, JOB_ID, AsyncJobRequester.system(), "test.continuation", "test", "biz-1", Map.of(), 3,
                null, AsyncJobTriggerMode.SCHEDULED, 0, null, null, NOW.minusSeconds(30), steps,
                AsyncJobStatus.WAITING_CALLBACK, 1, 0, "waiting", Map.of(), null, NOW.minusSeconds(5),
                NOW.minusSeconds(20), null, NOW.minusSeconds(5), 3L, null
        );
    }

    private static final class RecordingContinuationHandler implements AsyncJobResultWritebackHandler {

        private final ContinuationDatabase database;
        private final AsyncJobResult result;
        private final AtomicInteger handleCount = new AtomicInteger();

        private RecordingContinuationHandler(ContinuationDatabase database, AsyncJobResult result) {
            this.database = database;
            this.result = result;
        }

        @Override
        public String jobType() {
            return "test.continuation";
        }

        @Override
        public String evidenceStepName(AsyncJobWritebackContext context) {
            return "writeback-cloud-function-" + context.attempt();
        }

        @Override
        public AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command) {
            handleCount.incrementAndGet();
            if (database != null) {
                database.writeReceipt();
            }
            return new AsyncJobWritebackDecision(result, Map.of("receiptId", "receipt-1"));
        }

        private int handleCount() {
            return handleCount.get();
        }
    }

    private static final class RecordingTrigger implements AsyncJobTrigger {

        private final ContinuationDatabase database;
        private int triggerCount;
        private boolean sawCommittedPendingJob;

        private RecordingTrigger(ContinuationDatabase database) {
            this.database = database;
        }

        @Override
        public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
            return java.util.EnumSet.allOf(io.saasforge.asynctask.core.AsyncJobTriggerMode.class).contains(mode);
        }

        @Override
        public void trigger(AsyncJob job) {
            triggerCount += 1;
            sawCommittedPendingJob = AsyncJobStatus.PENDING.name().equals(database.committedJobStatus());
        }

        private int triggerCount() {
            return triggerCount;
        }

        private boolean sawCommittedPendingJob() {
            return sawCommittedPendingJob;
        }
    }

    private static final class JdbcProjectionRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final ContinuationDatabase database;
        private AsyncJob stored;
        private boolean failSave;

        private JdbcProjectionRepository(ContinuationDatabase database, AsyncJob stored) {
            this.database = database;
            this.stored = copy(stored);
            database.insertJob(stored.status());
        }
        public void save(AsyncJob job) {
            database.updateJob(job.status());
            if (failSave) {
                throw new IllegalStateException("job save failed");
            }
            AsyncJob saved = copy(job);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    stored = saved;
                }
            });
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return stored.jobId().equals(jobId) ? Optional.of(copy(stored)) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return stored.tenantId().equals(tenantId) && stored.jobId().equals(jobId)
                    ? Optional.of(copy(stored))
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

        private static AsyncJob copy(AsyncJob job) {
            return AsyncJob.rehydrate(
                    job.tenantId(), job.sourceAppId(), job.jobId(), job.requestedBy(), job.jobType(), job.bizType(),
                    job.bizId(), job.payload(), job.maxAttempts(), job.idempotencyKey(), job.triggerMode(), job.priority(),
                    job.timeoutAt(), job.traceId(), job.createdAt(), job.steps(), job.status(), job.attempts(),
                    job.progressPercent(), job.progressDescription(), job.resultPayload(), job.lastError(), job.nextRunAt(),
                    job.startedAt(), job.finishedAt(), job.updatedAt(), job.versionNo(), job.cancellationRequestedAt()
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

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new UnsupportedOperationException("test fixture does not support findWaitingCallbackTimedOut");
        }
}

    private static final class ContinuationDatabase {

        private final String databaseUrl = "jdbc:h2:mem:continuation_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        private final DriverManagerDataSource transactionDataSource = new DriverManagerDataSource(databaseUrl, "sa", "");
        private final JdbcTemplate transactionJdbc = new JdbcTemplate(transactionDataSource);
        private final JdbcTemplate observerJdbc = new JdbcTemplate(new DriverManagerDataSource(databaseUrl, "sa", ""));

        private ContinuationDatabase() {
            transactionJdbc.execute("create table callback_receipt (receipt_id bigint primary key)");
            transactionJdbc.execute("create table async_job_projection (job_id bigint primary key, status varchar(32))");
        }

        private TransactionTemplate transactionTemplate() {
            return new TransactionTemplate(transactionManager());
        }

        private DataSourceTransactionManager transactionManager() {
            return new DataSourceTransactionManager(transactionDataSource);
        }

        private void insertJob(AsyncJobStatus status) {
            transactionJdbc.update("insert into async_job_projection (job_id, status) values (?, ?)", JOB_ID, status.name());
        }

        private void updateJob(AsyncJobStatus status) {
            transactionJdbc.update("update async_job_projection set status = ? where job_id = ?", status.name(), JOB_ID);
        }

        private void writeReceipt() {
            transactionJdbc.update("insert into callback_receipt (receipt_id) values (?)", 1L);
        }

        private int committedReceiptCount() {
            return observerJdbc.queryForObject("select count(*) from callback_receipt", Integer.class);
        }

        private String committedJobStatus() {
            return observerJdbc.queryForObject(
                    "select status from async_job_projection where job_id = ?", String.class, JOB_ID
            );
        }
    }

    private static final class RollbackOnlyTransactionTemplate extends TransactionTemplate {

        private RollbackOnlyTransactionTemplate(DataSourceTransactionManager transactionManager) {
            super(transactionManager);
        }

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return super.execute(status -> {
                T result = action.doInTransaction(status);
                status.setRollbackOnly();
                return result;
            });
        }
    }
}
