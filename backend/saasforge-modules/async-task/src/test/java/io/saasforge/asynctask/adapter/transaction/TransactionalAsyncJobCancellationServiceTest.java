package io.saasforge.asynctask.adapter.transaction;

import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionalAsyncJobCancellationServiceTest {

    private static final Long TENANT_ID = 7L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void cancelsWaitingCallbackReceiptAndJobUnderOneLockedTransaction() {
        CancellationDatabase database = new CancellationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        ReceiptHook hook = new ReceiptHook(database, false);

        AsyncJob cancelled = service(repository, database.transactionTemplate(), hook).cancel(TENANT_ID, 1L, JOB_ID);

        assertThat(cancelled.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(repository.lockedJobId).isEqualTo(JOB_ID);
        assertThat(hook.cancelCalls).isEqualTo(1);
        assertThat(database.committedReceiptCancelled()).isTrue();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.CANCELLED.name());
    }

    @Test
    void dispatchesCancelledLifecycleHookAfterTransactionalCancellationCommits() {
        CancellationDatabase database = new CancellationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        ReceiptHook hook = new ReceiptHook(database, false);
        CommittedCancellationHook lifecycleHook = new CommittedCancellationHook(database);
        AsyncJobResultTransitionService transitionService = new AsyncJobResultTransitionService(
                clock,
                Duration.ofMinutes(1),
                new AsyncHookDispatcher(List.of(lifecycleHook))
        );
        TransactionalAsyncJobCancellationService cancellationService = new TransactionalAsyncJobCancellationService(
                repository,
                new AsyncJobWaitingCallbackPreparationRegistry(List.of(hook)),
                transitionService,
                clock,
                database.transactionTemplate()
        );

        AsyncJob cancelled = cancellationService.cancel(TENANT_ID, 1L, JOB_ID);

        assertThat(cancelled.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(lifecycleHook.events).containsExactly(
                "CANCELLED:" + JOB_ID + ":receipt=true:jobStatus=CANCELLED"
        );
    }

    @Test
    void rollsBackCallbackReceiptCancellationAndPersistedJobCancellationWhenSaveFails() {
        CancellationDatabase database = new CancellationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        repository.failAfterSave = true;
        ReceiptHook hook = new ReceiptHook(database, false);

        assertThatThrownBy(() -> service(repository, database.transactionTemplate(), hook).cancel(TENANT_ID, 1L, JOB_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("job save failed");

        assertThat(repository.lockedJobId).isEqualTo(JOB_ID);
        assertThat(hook.cancelCalls).isEqualTo(1);
        assertThat(database.committedReceiptCancelled()).isFalse();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK.name());
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
    }

    @Test
    void recordsRunningCancellationIntentWithoutCallingCallbackHook() {
        CancellationDatabase database = new CancellationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, runningJob());
        ReceiptHook hook = new ReceiptHook(database, false);

        AsyncJob cancellationRequested = service(repository, database.transactionTemplate(), hook).cancel(TENANT_ID, 1L, JOB_ID);

        assertThat(cancellationRequested.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(cancellationRequested.cancellationRequestedAt()).isEqualTo(NOW);
        assertThat(hook.cancelCalls).isZero();
        assertThat(database.committedReceiptCancelled()).isFalse();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.RUNNING.name());
    }

    @Test
    void cancelsLegacyWaitingCallbackJobWhenNoPreparationHookIsRegistered() {
        CancellationDatabase database = new CancellationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        TransactionalAsyncJobCancellationService cancellationService = new TransactionalAsyncJobCancellationService(
                repository,
                new AsyncJobWaitingCallbackPreparationRegistry(List.of()),
                clock,
                database.transactionTemplate()
        );

        AsyncJob cancelled = cancellationService.cancel(TENANT_ID, 1L, JOB_ID);

        assertThat(cancelled.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(repository.lockedJobId).isEqualTo(JOB_ID);
        assertThat(database.committedReceiptCancelled()).isFalse();
        assertThat(database.committedJobStatus()).isEqualTo(AsyncJobStatus.CANCELLED.name());
    }

    @Test
    void controlServiceDelegatesCallbackCancellationWhenTransactionalServiceIsConfigured() {
        CancellationDatabase database = new CancellationDatabase();
        JdbcProjectionRepository repository = new JdbcProjectionRepository(database, waitingCallbackJob());
        ReceiptHook hook = new ReceiptHook(database, false);
        TransactionalAsyncJobCancellationService cancellationService = service(
                repository,
                database.transactionTemplate(),
                hook
        );
        AsyncJobControlService controlService = new AsyncJobControlService(
                repository,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled(),
                cancellationService::cancel
        );

        AsyncJob cancelled = controlService.cancel(TENANT_ID, 1L, JOB_ID);

        assertThat(cancelled.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(hook.cancelCalls).isEqualTo(1);
        assertThat(database.committedReceiptCancelled()).isTrue();
    }

    private TransactionalAsyncJobCancellationService service(
            AsyncJobRepository repository,
            TransactionTemplate transactionTemplate,
            AsyncJobWaitingCallbackPreparationHook hook
    ) {
        return new TransactionalAsyncJobCancellationService(
                repository,
                new AsyncJobWaitingCallbackPreparationRegistry(List.of(hook)),
                clock,
                transactionTemplate
        );
    }

    private static AsyncJob waitingCallbackJob() {
        AsyncJob job = runningJob();
        new AsyncJobResultTransitionService(
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMinutes(1),
                AsyncHookDispatcher.noop()
        ).apply(job, AsyncJobResult.waitingForCallback("waiting for receipt", Map.of()));
        return job;
    }

    private static AsyncJob runningJob() {
        AsyncJob job = AsyncJob.create(TENANT_ID, 1L, JOB_ID, "file.parse", "file", "file-1", Map.of(), 2, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5), null, NOW.minusSeconds(2));
        job.markRunning(NOW.minusSeconds(1));
        return job;
    }

    private static final class ReceiptHook implements AsyncJobWaitingCallbackPreparationHook {

        private final CancellationDatabase database;
        private final boolean failAfterReceiptCancellation;
        private int cancelCalls;

        private ReceiptHook(CancellationDatabase database, boolean failAfterReceiptCancellation) {
            this.database = database;
            this.failAfterReceiptCancellation = failAfterReceiptCancellation;
        }

        @Override
        public String jobType() {
            return "file.parse";
        }

        @Override
        public AsyncJobWaitingCallbackPrepared prepare(
                AsyncJob job,
                AsyncJobWaitingCallbackPreparation preparation,
                Instant now
        ) {
            throw new UnsupportedOperationException("prepare is not used by cancellation");
        }

        @Override
        public void cancel(AsyncJob job, Instant now) {
            cancelCalls += 1;
            database.cancelReceipt();
            if (failAfterReceiptCancellation) {
                throw new IllegalStateException("receipt cancellation failed");
            }
        }
    }

    private static final class CommittedCancellationHook implements AsyncJobHook {

        private final CancellationDatabase database;
        private final List<String> events = new java.util.ArrayList<>();

        private CommittedCancellationHook(CancellationDatabase database) {
            this.database = database;
        }

        @Override
        public void onCancelled(AsyncJob job) {
            events.add("CANCELLED:" + job.jobId()
                    + ":receipt=" + database.committedReceiptCancelled()
                    + ":jobStatus=" + database.committedJobStatus());
        }
    }

    private static final class JdbcProjectionRepository implements AsyncJobRepository {
        @Override public void insert(AsyncJob job) { save(job); }

        @Override public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            save(job);
            return true;
        }


        private final CancellationDatabase database;
        private AsyncJob stored;
        private Long lockedJobId;
        private boolean failAfterSave;

        private JdbcProjectionRepository(CancellationDatabase database, AsyncJob stored) {
            this.database = database;
            this.stored = copy(stored);
            database.insertJob(stored.status());
        }
        public void save(AsyncJob job) {
            AsyncJob saved = copy(job);
            database.updateJob(job.status());
            if (failAfterSave) {
                throw new IllegalStateException("job save failed");
            }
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
            return findById(tenantId, sourceAppId, jobId).flatMap(job -> findByIdForUpdate(tenantId, jobId));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            lockedJobId = jobId;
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

    private static final class CancellationDatabase {

        private final String databaseUrl = "jdbc:h2:mem:async_cancellation_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        private final DriverManagerDataSource transactionDataSource = new DriverManagerDataSource(databaseUrl, "sa", "");
        private final JdbcTemplate transactionJdbc = new JdbcTemplate(transactionDataSource);
        private final JdbcTemplate observerJdbc = new JdbcTemplate(new DriverManagerDataSource(databaseUrl, "sa", ""));

        private CancellationDatabase() {
            transactionJdbc.execute("create table callback_receipt (receipt_id bigint primary key, cancelled boolean)");
            transactionJdbc.execute("create table async_job_projection (job_id bigint primary key, status varchar(32))");
            transactionJdbc.update("insert into callback_receipt (receipt_id, cancelled) values (?, ?)", 1L, false);
        }

        private TransactionTemplate transactionTemplate() {
            return new TransactionTemplate(new DataSourceTransactionManager(transactionDataSource));
        }

        private void insertJob(AsyncJobStatus status) {
            transactionJdbc.update("insert into async_job_projection (job_id, status) values (?, ?)", JOB_ID, status.name());
        }

        private void updateJob(AsyncJobStatus status) {
            transactionJdbc.update("update async_job_projection set status = ? where job_id = ?", status.name(), JOB_ID);
        }

        private void cancelReceipt() {
            transactionJdbc.update("update callback_receipt set cancelled = true where receipt_id = ?", 1L);
        }

        private boolean committedReceiptCancelled() {
            return observerJdbc.queryForObject(
                    "select cancelled from callback_receipt where receipt_id = ?",
                    Boolean.class,
                    1L
            );
        }

        private String committedJobStatus() {
            return observerJdbc.queryForObject(
                    "select status from async_job_projection where job_id = ?",
                    String.class,
                    JOB_ID
            );
        }
    }
}
